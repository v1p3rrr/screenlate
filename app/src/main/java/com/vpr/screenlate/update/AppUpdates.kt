package com.vpr.screenlate.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.vpr.screenlate.BuildConfig
import com.vpr.screenlate.R
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.network.OfflineModeException
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

enum class UpdateError {
    /** The release list or the APK could not be downloaded. */
    NETWORK,

    /** The release has no APK for this device. */
    NO_APK,

    /** The APK is not a newer Screenlate signed with the same key. */
    BAD_APK,

    /** Android refused or aborted the installation. */
    INSTALL_FAILED,
}

sealed interface UpdateState {
    data object Idle : UpdateState

    data object Checking : UpdateState

    data object UpToDate : UpdateState

    data class Available(val release: Release) : UpdateState

    data class Downloading(
        val release: Release,
        val fraction: Float,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
    ) : UpdateState

    /**
     * Handed to Android, which closes the app when the update is installed. [confirmation] is Android's prompt when
     * it asks the user first; kept so the user can open it again if it did not show (e.g. the app was in the
     * background).
     */
    data class Installing(val release: Release, val confirmation: Intent? = null) : UpdateState

    data class Failed(val error: UpdateError, val release: Release?) : UpdateState
}

/**
 * Updates from GitHub Releases for release builds: finds a newer stable release, downloads the APK for this device,
 * checks it and installs it through [PackageInstaller]. Android installs without asking where it allows that (the
 * app installed the current version itself, Android 12+); otherwise it shows its own prompt.
 */
@Singleton
class AppUpdates internal constructor(
    private val context: Context,
    private val client: OkHttpClient,
    private val settings: UpdateSettingsRepository,
    private val appSettings: AppSettingsRepository,
    private val installedCodeProvider: () -> Long,
    private val isCommitted: (PendingUpdate) -> Boolean,
    private val notifyConfirmation: (Release, Intent) -> Unit,
    private val startConfirmActivity: (Intent) -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val abandonSession: (Int) -> Unit = {},
    private val cancelConfirmation: () -> Unit = {},
    val supported: Boolean = !BuildConfig.DEBUG,
    private val installTimestamps: () -> Pair<Long, Long> = { 0L to 0L },
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        client: OkHttpClient,
        settings: UpdateSettingsRepository,
        appSettings: AppSettingsRepository,
    ) : this(
        context = context,
        client = client,
        settings = settings,
        appSettings = appSettings,
        installedCodeProvider = {
            PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
        },
        isCommitted = { pending ->
            isSessionSealed(context.packageManager.packageInstaller, pending.sessionId)
        },
        notifyConfirmation = { release, prompt -> postConfirmNotification(context, release, prompt) },
        startConfirmActivity = { prompt ->
            runCatching { context.startActivity(prompt) }.onFailure { Log.w(TAG, "Cannot open the install prompt", it.redacted()) }
        },
        abandonSession = { id -> context.packageManager.packageInstaller.abandonSession(id) },
        cancelConfirmation = { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) },
        installTimestamps = {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.firstInstallTime to info.lastUpdateTime
        },
    )

    private var job: Job? = null
    private var checkJob: Deferred<UpdateState>? = null
    private val sessionLock = Mutex()
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState

    private val recovery = scope.launch {
        runCatching { sessionLock.withLock { restorePendingUpdate() } }
            .onFailure { Log.w(TAG, "Cannot recover the update session", it.redacted()) }
    }

    /** Restores an in-flight install session after process death, promotes completed release notes, and clears stale metadata. */
    private suspend fun restorePendingUpdate() {
        val currentCode = installedCodeProvider()
        val pending = settings.pendingUpdate()
        if (pending != null) {
            val pendingCode = Releases.versionCode(pending.release.tag)?.toLong()
            if (pendingCode != null && pendingCode == currentCode) {
                // Save notes before clearing pending so a crash cannot lose the post-update card.
                settings.setInstalledRelease(pending.release)
                runCatching { abandonSession(pending.sessionId) }
                settings.setPendingUpdate(null)
                cancelConfirmation()
            } else if (!Releases.isNewer(pending.release, currentCode) || !isCommitted(pending)) {
                runCatching { abandonSession(pending.sessionId) }
                settings.setPendingUpdate(null)
                cancelConfirmation()
            } else {
                val confirmation = pending.confirmationUri?.let { uri ->
                    runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull()
                }
                mutableState.value = UpdateState.Installing(pending.release, confirmation)
            }
        }

        val currentInstalled = settings.installedRelease()
        if (currentInstalled != null && Releases.versionCode(currentInstalled.tag)?.toLong() != currentCode) {
            settings.setInstalledRelease(null)
        }

        val lastSeen = settings.lastSeenVersionCode()
        if (lastSeen != currentCode) {
            val (firstInstall, lastUpdate) = runCatching { installTimestamps() }.getOrDefault(0L to 0L)
            val timestampsValid = firstInstall > 0L && lastUpdate > 0L
            val isFreshInstall = lastSeen == null && timestampsValid && lastUpdate <= firstInstall
            if (isFreshInstall && pending == null && currentInstalled != null) {
                settings.setInstalledRelease(null)
            }
            settings.setLastSeenVersionCode(currentCode)
        }
    }

    internal val installedVersionCode: Long by lazy { installedCodeProvider() }

    private val installedCode: Long
        get() = installedVersionCode

    /** The automatic check when the app opens: at most once a day, and only when announcements are on. */
    suspend fun checkIfDue() {
        val current = settings.current()
        if (!supported || !current.announce || System.currentTimeMillis() - current.lastCheck < CHECK_INTERVAL_MS ||
            appSettings.isOfflineForNetwork()
        ) return
        settings.setLastCheck(System.currentTimeMillis())
        check()
    }

    /**
     * Looks for a newer release; returns the resulting state. Runs in the updater's own scope, so a caller that goes
     * away (the screen is closed) does not leave the state at [UpdateState.Checking]; a check already running is
     * joined.
     */
    suspend fun check(): UpdateState {
        recovery.join()
        if (!supported || appSettings.isOfflineForNetwork() || job?.isActive == true || state.value is UpdateState.Installing) return state.value
        val running = checkJob?.takeIf { it.isActive } ?: scope.async {
            val previous = state.value
            mutableState.value = UpdateState.Checking
            val next = runCatching { fetchLatest() }
                .map { release -> if (Releases.isNewer(release, installedCode)) UpdateState.Available(release) else UpdateState.UpToDate }
                .onFailure { Log.w(TAG, "Update check failed", it.redacted()) }
                .getOrElse {
                    if (it is OfflineModeException || appSettings.isOfflineForNetwork()) previous
                    else UpdateState.Failed(UpdateError.NETWORK, null)
                }
            mutableState.value = next
            next
        }.also { checkJob = it }
        return running.await()
    }

    suspend fun setAnnounced(release: Release) = settings.setAnnounced(release.tag)

    /** Whether Android lets Screenlate install APKs; otherwise the user allows it in the system settings first. */
    fun canInstall(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            @Suppress("DEPRECATION")
            android.provider.Settings.Secure.getInt(
                context.contentResolver,
                android.provider.Settings.Secure.INSTALL_NON_MARKET_APPS,
                0,
            ) == 1
        }

    /** Downloads and installs [release]; progress and errors go to [state]. A check running meanwhile is waited for. */
    fun update(release: Release) {
        if (!supported || job?.isActive == true) return
        val check = checkJob?.takeIf { it.isActive }
        job = scope.launch {
            recovery.join()
            if (state.value is UpdateState.Installing) return@launch
            // Its result would otherwise replace the download's progress.
            check?.join()
            if (appSettings.isOfflineForNetwork()) return@launch
            val asset = Releases.apkFor(release, Build.SUPPORTED_ABIS.orEmpty().toList())
            if (asset == null) {
                mutableState.value = UpdateState.Failed(UpdateError.NO_APK, release)
                return@launch
            }
            mutableState.value = UpdateState.Downloading(release, 0f, 0L, asset.size.coerceAtLeast(0L))
            val file = runCatching { download(asset, release) }
                .onFailure { Log.w(TAG, "Update download failed", it.redacted()) }
                .getOrElse {
                    mutableState.value = if (it is OfflineModeException || appSettings.isOfflineForNetwork()) {
                        UpdateState.Available(release)
                    } else UpdateState.Failed(UpdateError.NETWORK, release)
                    return@launch
                }
            if (!verify(file)) {
                file.delete()
                mutableState.value = UpdateState.Failed(UpdateError.BAD_APK, release)
                return@launch
            }
            mutableState.value = UpdateState.Installing(release)
            runCatching { install(file, release) }
                .onFailure {
                    Log.w(TAG, "Update install failed", it.redacted())
                    mutableState.value = UpdateState.Failed(UpdateError.INSTALL_FAILED, release)
                }
        }
    }

    /** Status of the install session, from [UpdateReceiver]. */
    internal fun onInstallStatus(sessionId: Int, status: Int, confirmation: Intent?): Job = scope.launch {
        recovery.join()
        sessionLock.withLock {
            val pending = settings.pendingUpdate()?.takeIf { it.sessionId == sessionId } ?: return@withLock
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> confirmation?.let { prompt ->
                    prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // This intent comes from Android's private, session-scoped callback. Keep it so the About
                    // screen can reopen the installer even if notifications are disabled and the process dies.
                    runCatching { settings.setPendingUpdate(pending.copy(confirmationUri = prompt.toUri(Intent.URI_INTENT_SCHEME))) }
                        .onFailure { Log.w(TAG, "Cannot save the install prompt", it.redacted()) }
                    mutableState.value = UpdateState.Installing(pending.release, prompt)
                    runCatching { notifyConfirmation(pending.release, prompt) }
                    confirm(prompt)
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    settings.setInstalledRelease(pending.release)
                    settings.setPendingUpdate(null)
                    cancelConfirmation()
                    mutableState.value = UpdateState.UpToDate
                }
                else -> {
                    Log.w(TAG, "Update install ended with status $status")
                    settings.setPendingUpdate(null)
                    cancelConfirmation()
                    mutableState.value = UpdateState.Failed(UpdateError.INSTALL_FAILED, pending.release)
                }
            }
        }
    }

    /** Opens Android's install prompt of the update being installed. */
    fun confirm(prompt: Intent) {
        startConfirmActivity(prompt)
    }

    private fun fetchLatest(): Release = client.newCall(Request.Builder().url(BuildConfig.UPDATE_FEED).header("Accept", "application/vnd.github+json").build())
        .execute()
        .use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            Releases.parse(response.body.string())
        }

    private fun download(asset: ReleaseAsset, release: Release): File {
        val directory = File(context.cacheDir, DIRECTORY).apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(directory, "update.apk")
        try {
            downloadTo(file, asset, release)
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
        return file
    }

    internal fun downloadTo(file: File, asset: ReleaseAsset, release: Release) {
        client.newCall(Request.Builder().url(asset.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val total = response.body.contentLength().takeIf { it > 0 } ?: asset.size.coerceAtLeast(0L)
            mutableState.value = UpdateState.Downloading(release, 0f, 0L, total)
            response.body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER)
                    var copied = 0L
                    var reportedFraction = 0f
                    var reportedBytes = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        val fraction = if (total > 0L) (copied.toFloat() / total).coerceIn(0f, 1f) else 0f
                        val shouldReport = if (total > 0L) {
                            fraction - reportedFraction >= PROGRESS_STEP
                        } else {
                            copied - reportedBytes >= UNKNOWN_TOTAL_STEP_BYTES
                        }
                        if (shouldReport) {
                            reportedFraction = fraction
                            reportedBytes = copied
                            mutableState.value = UpdateState.Downloading(release, fraction, copied, total)
                        }
                    }
                    if (copied != reportedBytes) {
                        val finalFraction = if (total > 0L) (copied.toFloat() / total).coerceIn(0f, 1f) else 0f
                        mutableState.value = UpdateState.Downloading(release, finalFraction, copied, total)
                    }
                }
            }
        }
    }

    /** A newer version of this app signed with the same certificates. */
    private fun verify(file: File): Boolean = runCatching {
        val packageManager = context.packageManager
        val (archive, installed, sameSignatures) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val arch = packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
            val inst = packageManager.getPackageInfo(context.packageName, flags)
            Triple(arch, inst, arch.signingInfo?.apkContentsSigners?.toSet() == inst.signingInfo?.apkContentsSigners?.toSet())
        } else {
            @Suppress("DEPRECATION")
            val flags = PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            val arch = packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
            @Suppress("DEPRECATION")
            val inst = packageManager.getPackageInfo(context.packageName, flags)
            @Suppress("DEPRECATION")
            val matches = arch.signatures?.toSet() == inst.signatures?.toSet()
            Triple(arch, inst, matches)
        }
        archive.packageName == context.packageName &&
            PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed) &&
            sameSignatures
    }.getOrDefault(false)

    private suspend fun install(file: File, release: Release) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        // A session that fails before its commit is abandoned, so the staged copy does not stay on the device.
        try {
            sessionLock.withLock {
                val pending = PendingUpdate(release, id)
                settings.setPendingUpdate(pending)
                commit(installer, id, file)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            settings.setPendingUpdate(null)
            throw e
        }
    }

    private fun commit(installer: PackageInstaller, id: Int, file: File) {
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite(STAGED_APK, 0, file.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION)
            // Mutable: the installer adds the status and, if needed, the confirmation intent.
            val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }

    private companion object {
        const val TAG = "AppUpdates"
        const val DIRECTORY = "updates"
        const val STAGED_APK = "screenlate.apk"
        const val BUFFER = 64 * 1024
        const val PROGRESS_STEP = 0.01f
        const val UNKNOWN_TOTAL_STEP_BYTES = 256L * 1024L
        const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        const val CHANNEL_ID = "app_updates"
        const val NOTIFICATION_ID = 5

        fun isSessionSealed(installer: PackageInstaller, id: Int): Boolean {
            val info = installer.getSessionInfo(id) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return info.isSealed
            // API 24–25 has no SessionInfo.isSealed(). Opening a write stream on an owned live session is refused
            // after sealing. Do not write to it: a session still open for writes will be abandoned.
            return try {
                installer.openSession(id).use { it.openWrite(STAGED_APK, 0, -1).close() }
                false
            } catch (_: SecurityException) {
                installer.getSessionInfo(id) != null
            }
        }

        @SuppressLint("MissingPermission")
        fun postConfirmNotification(context: Context, release: Release, prompt: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.update_title),
                    NotificationManager.IMPORTANCE_HIGH,
                )
                context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            }
            val open = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                prompt,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_update)
                .setContentTitle(context.getString(R.string.update_available_title, release.tag))
                .setContentText(context.getString(R.string.update_confirm_install))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
            runCatching { manager.notify(NOTIFICATION_ID, notification) }
        }
    }
}
