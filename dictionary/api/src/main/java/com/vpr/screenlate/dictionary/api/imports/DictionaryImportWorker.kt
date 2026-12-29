package com.vpr.screenlate.dictionary.api.imports

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.dictionary.api.languages.InstalledLanguages
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.NotificationProgressThrottle
import com.vpr.screenlate.core.common.network.OfflineModeException
import com.vpr.screenlate.core.common.redactUrl
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.DownloadSourcePreference
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.dictionary.api.DictionaryImportException
import com.vpr.screenlate.dictionary.api.R
import com.vpr.screenlate.dictionary.api.catalog.ASSET_URL_PREFIX
import com.vpr.screenlate.dictionary.api.catalog.BUILD_CORPUS_COUNTS
import com.vpr.screenlate.dictionary.api.catalog.BUILD_FORMS
import com.vpr.screenlate.dictionary.api.catalog.CatalogEntry
import com.vpr.screenlate.dictionary.api.catalog.DictionaryCatalog
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryStorage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Imports dictionaries in the background: the archives bundled in the APK, a local archive file, or an
 * archive downloaded from a URL; builds the dictionaries the catalog has as source files ([CatalogEntry.build]); also
 * downloads on-device recognition models of the catalog. Runs as a foreground `dataSync` job so the system does not
 * stop a long import.
 */
@HiltWorker
class DictionaryImportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: DictionaryRepository,
    private val storage: DictionaryStorage,
    private val bundled: BundledDictionaries,
    private val catalog: DictionaryCatalog,
    private val installedLanguages: InstalledLanguages,
    private val imports: DictionaryImports,
    private val profiles: LanguageProfiles,
    private val models: ModelInstaller,
    httpClient: OkHttpClient,
) : CoroutineWorker(context, params) {
    // Some mobile networks freeze a connection to a foreign host; after 20 s without data the download counts as
    // broken off and queues its next try behind the other tasks.
    private val downloadClient = httpClient.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()

    /** Languages for dictionaries whose index.json names none. */
    private val catalogEntries: List<CatalogEntry> by lazy { catalog.local() }

    /** The notification shows no Cancel ([importArchive]). */
    private var cancelHidden = false
    @Volatile
    private var foregroundStarted = false
    @Volatile
    private var channelCreated = false
    @Volatile
    private var lastNotificationPercent = -1
    private val cancelIntent by lazy { ImportCancelReceiver.intent(applicationContext, id) }
    private val notificationThrottle = NotificationProgressThrottle()

    /**
     * Whether this run is counted as one the app did not die in ([DictionaryImports.markStopped]): set while it
     * downloads or waits for another task's import, so that a death then does not count towards [MAX_RUN_ATTEMPTS].
     */
    private var uncounted = false

    override suspend fun doWork(): Result = imports.tracked {
        val source = inputData.getString(KEY_SOURCE)
        Log.i(TAG, "Task $id ($source) started, run ${runAttemptCount + 1}")
        try {
            withContext(Dispatchers.IO) {
                val ended = imports.endOf(id)
                // WorkManager counts every run, also those the system stopped; only deaths of the app count here.
                val interrupted = interruptions(runAttemptCount, imports.stopsOf(id))
                val result = when {
                    // WorkManager stopped the last run just as it ended and dropped its result; the task stays as it ended.
                    ended != null -> {
                        Log.i(TAG, "Task $id ended in its last run; not run again")
                        Result.success(ended)
                    }
                    imports.isCancelled(id) -> cancelled(started = false)
                    // Started over once after the app died during it; a second death may well be the import's own
                    // doing, e.g. a damaged archive, and another try would only repeat it.
                    interrupted >= MAX_RUN_ATTEMPTS -> {
                        Log.w(TAG, "Task $id interrupted $interrupted times; not started again")
                        removeLeftovers()
                        // Likely the import's own doing: a resumed download starts over.
                        discardInput()
                        // App starts queue the bundled install again; the same archives would end the same way. A
                        // failed work would fail the imports queued after it, so a failed write is only logged.
                        if (source == SOURCE_BUNDLED) {
                            try {
                                bundled.pauseUntilUpdate()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Pausing the bundled install failed", e)
                            }
                        }
                        Result.success(resumable(workDataOf(KEY_INTERRUPTED to true, KEY_PAUSED to (source == SOURCE_BUNDLED))))
                    }
                    else -> {
                        removeLeftovers()
                        imports.cancellable(id) { work() } ?: cancelled(started = true)
                    }
                }
                ended(result.outputData)
                result
            }
        } catch (e: CancellationException) {
            if (!isStopped) throw e
            // Cancelled by a dictionary reset, or stopped by the system, which runs it again later: once the network is
            // back after a stop for its loss.
            val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopReason else WorkInfo.STOP_REASON_UNKNOWN
            Log.i(TAG, "Task $id stopped by WorkManager (reason $reason): ${afterStop(reason)}")
            withContext(NonCancellable) {
                try {
                    if (!uncounted) imports.markStopped(id)
                } catch (e: Exception) {
                    Log.w(TAG, "Recording the stop failed: ${e.javaClass.simpleName}")
                }
            }
            throw e
        }
    }

    private fun cancelled(started: Boolean): Result {
        Log.i(TAG, if (started) "Task $id cancelled while running" else "Task $id cancelled before it started")
        // A task cancelled before it ran never got to the clean-up at the end of its run.
        discardInput()
        return Result.success(workDataOf(KEY_CANCELLED to true))
    }

    /**
     * Records the task's end ([DictionaryImports.recordEnd]) before anything else of the run, then forgets its cancel
     * and stops: a stop by WorkManager from here on drops the [output], and the run it starts then ends with it.
     */
    private suspend fun ended(output: Data) {
        withContext(NonCancellable) {
            try {
                imports.recordEnd(id, output)
            } catch (e: Exception) {
                Log.w(TAG, "Recording the end of task $id failed: ${e.javaClass.simpleName}")
            }
        }
        imports.forgetCancel(id)
        imports.forgetStops(id)
    }

    /**
     * The first import of a process removes what imports cut short by an earlier process left behind, before it
     * needs the space itself; an import started again after the process died writes new files. One cancelled before
     * it got to that leaves it to the next.
     */
    private suspend fun removeLeftovers() {
        if (imports.leftoversRemoved) return
        try {
            repository.cleanUp(imports.archivesInUse())
            imports.forgetEnded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Removing import leftovers failed", e)
        }
        imports.leftoversRemoved = true
    }

    private suspend fun work(): Result {
        val name = inputData.getString(KEY_NAME).orEmpty()
        try {
            setForeground(foregroundInfo(shownName()))
            foregroundStarted = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Task $id runs without a foreground service: ${e.javaClass.simpleName}")
        }
        val started = System.currentTimeMillis()
        // Failures are results with an error: a failed work would fail every import queued after it unrun.
        val output = try {
            val titles = when (inputData.getString(KEY_SOURCE)) {
                SOURCE_BUNDLED -> oneImportAtATime(name) { installBundled() }
                SOURCE_FILE -> oneImportAtATime(name) { listOf(importFile(File(requireNotNull(inputData.getString(KEY_PATH))))) }
                SOURCE_YOMITAN_BACKUP -> oneImportAtATime(name) { importCollection(name) }
                SOURCE_URL -> {
                    // Reading the index and connecting take a moment; the task says it is downloading meanwhile.
                    setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_DOWNLOAD))
                    val entry = inputData.getString(KEY_ENTRY_ID)?.let { id -> catalogEntries.firstOrNull { it.id == id } }
                    val replaces = inputData.getLong(KEY_REPLACE_ID, -1L).takeIf { it >= 0 }
                    val existingRoute = replaces?.let { repository.get(it)?.installRoute }
                    val routes = planRoutesForTask(inputData, entry, existingRoute, imports.downloadSource())
                    runRoutedDownload(routes, entry, name)
                }
                SOURCE_MODEL -> {
                    setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_DOWNLOAD))
                    val id = inputData.getString(KEY_ENTRY_ID)
                    val entry = catalogEntries.firstOrNull { it.id == id && it.isModel } ?: error("The model is not in the catalog")
                    listOf(
                        download(entry.downloadUrl, name) { archive, _ ->
                            models.install(entry, archive)
                            entry.title
                        },
                    )
                }
                else -> error("Unknown import source")
            }
            Log.i(TAG, "Task $id done in ${System.currentTimeMillis() - started} ms, installed: $titles")
            workDataOf(KEY_TITLES to titles.toTypedArray())
        } catch (e: CancellationException) {
            throw e
        } catch (e: DownloadBrokeOffException) {
            val retries = inputData.getInt(KEY_RETRIES, 0)
            if (retries < MAX_RETRIES) {
                // Queued again at the end: the tasks behind it do not wait for a host that does not answer.
                val next = imports.requeue(id, inputData, tags, retries + 1) { isStopped }
                    // Stopped by WorkManager meanwhile, which runs this task again, or cancelled by the user.
                    ?: throw CancellationException("Task $id ended while it was queued again")
                Log.w(TAG, "Task $id: the download broke off (${e.cause?.javaClass?.simpleName}); retry ${retries + 1} of $MAX_RETRIES queued as $next")
                return Result.success(workDataOf(KEY_REQUEUED to true))
            }
            Log.w(TAG, "Task $id: the download broke off $MAX_RETRIES times; stopped", e.cause?.redacted())
            resumable(workDataOf(KEY_ERROR to e.reason().take(MAX_ERROR_LENGTH), KEY_DOWNLOAD_STOPPED to true, KEY_CONNECTION_LOST to true))
        } catch (e: ResumableDownload.FinalStatusException) {
            Log.w(TAG, "Task $id: the server answered HTTP ${e.code}")
            resumable(workDataOf(KEY_ERROR to "HTTP ${e.code}", KEY_DOWNLOAD_STOPPED to true))
        } catch (e: NotEnoughSpaceException) {
            Log.w(TAG, "Task $id: not enough space: ${e.neededBytes shr 20} MB needed, ${e.freeBytes shr 20} MB free")
            workDataOf(KEY_ERROR to e.message, KEY_NEEDED_BYTES to e.neededBytes, KEY_FREE_BYTES to e.freeBytes)
        } catch (e: Exception) {
            Log.w(TAG, "Task $id failed after ${System.currentTimeMillis() - started} ms", e.redacted())
            // Work data is limited to 10 KB.
            resumable(workDataOf(KEY_ERROR to (e.message ?: e.javaClass.simpleName).take(MAX_ERROR_LENGTH)))
        }
        return Result.success(output)
    }

    /** [output] of a failed download with what [DictionaryImports.resume] needs; other imports' output as it is. */
    private fun resumable(output: Data): Data {
        val source = inputData.getString(KEY_SOURCE)
        if (source != SOURCE_URL && source != SOURCE_MODEL) return output
        return Data.Builder()
            .putAll(inputData.keyValueMap.filterKeys { it in DictionaryImports.RESUME_KEYS })
            .putAll(output)
            .putBoolean(KEY_RESUMABLE, true)
            .build()
    }

    /** Counts this run as one the app did not die in; once per run. */
    private suspend fun countRunAsStopped() {
        if (uncounted) return
        imports.markStopped(id)
        uncounted = true
    }

    /** Takes back [countRunAsStopped]: what follows counts again. */
    private suspend fun countRunAgain() {
        if (!uncounted) return
        imports.unmarkStopped(id)
        uncounted = false
    }

    /**
     * Runs the import step [block] once no other task imports ([DictionaryImports.importing]). While it waits, the
     * task shows as waiting, and a death of the app, likely caused by the other import, does not count against it.
     */
    private suspend fun <T> oneImportAtATime(name: String, block: suspend () -> T): T = imports.importing(
        onWait = {
            Log.i(TAG, "Task $id waits for another import")
            countRunAsStopped()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_WAIT))
        },
    ) {
        countRunAgain()
        block()
    }

    private suspend fun installBundled(): List<String> {
        if (bundled.isPaused()) {
            Log.w(TAG, "Bundled install skipped: paused until the app is updated")
            return emptyList()
        }
        // Their language may be off, or not chosen yet on a first run; turning it on installs them.
        val wanted = !profiles.firstRunPending.first() && bundled.language in profiles.current().turnedOn
        if (!wanted) Log.i(TAG, "Bundled install skipped: their language is off")
        val pending = if (wanted) bundled.pending { repository.getAll().map { BundledDictionaries.Copy(it.title, it.revision) } } else emptyList()
        return pending.map { asset ->
            Log.i(TAG, "Installing ${asset.name} (${asset.size shr 10} KB)")
            // The dictionary's own title, as the Dictionaries screen will list it; the file name only if unreadable.
            val name = bundled.titleOf(asset) ?: asset.displayName
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT, KEY_SOURCE to SOURCE_BUNDLED))
            val archive = storage.newArchiveFile()
            try {
                bundled.copy(asset, archive)
                val started = System.currentTimeMillis()
                val dictionary = importArchive(archive, isBundled = true)
                bundled.markInstalled(asset, dictionary.title, dictionary.revision)
                Log.i(TAG, "Installed ${dictionary.title} in ${System.currentTimeMillis() - started} ms")
                dictionary.title
            } finally {
                archive.delete()
            }
        }.also {
            repository.fillBundledTagNotes(bundled::tagNotesOf)
            repository.decodeStoredTexts()
            repository.replaceIndexAll(catalogEntries)
            try {
                installedLanguages.fillOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Filling in languages failed", e)
            }
        }
    }

    private suspend fun importFile(archive: File): String {
        Log.i(TAG, "Importing a file of ${archive.length() shr 10} KB")
        setProgress(workDataOf(KEY_STAGE to STAGE_IMPORT))
        try {
            return importArchive(archive).title
        } finally {
            discardInput()
        }
    }

    /**
     * Deletes the copy of the picked file this import reads and gives back the access to the file it kept; deletes
     * what a download got so far.
     */
    private fun discardInput() {
        val path = inputData.getString(KEY_PATH)
        when (inputData.getString(KEY_SOURCE)) {
            SOURCE_URL, SOURCE_MODEL -> inputData.getString(KEY_ARCHIVE)?.let { name ->
                val archive = storage.downloadFile(name)
                archive.delete()
                storage.downloadState(archive).delete()
            }
            SOURCE_FILE -> if (inputData.getBoolean(KEY_DELETE_FILE, false)) path?.let { File(it).delete() }
            SOURCE_YOMITAN_BACKUP -> {
                path?.let { File(it).delete() }
                inputData.getString(KEY_URI)?.let { uri ->
                    runCatching {
                        applicationContext.contentResolver
                            .releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
        }
    }

    /**
     * Splits a Yomitan collection export into archives of the chosen dictionaries and imports them one by one.
     * The export is read from the picked document when the app kept access to it, otherwise from a copy.
     *
     * A first pass measures the chosen dictionaries: the archives are written uncompressed when there is room
     * for that, compressed when only that fits, and nothing is written when even that does not fit. With plenty of
     * room ([CollectionSpace.clearlyEnough]) the pass is skipped and the archives are uncompressed. Free space leaves
     * out the cache the system could clear: counting it would need `StorageManager.allocateBytes` before writing.
     */
    @SuppressLint("UsableSpace")
    private suspend fun importCollection(name: String): List<String> {
        val uri = inputData.getString(KEY_URI)?.toUri()
        val copy = inputData.getString(KEY_PATH)?.let(::File)
        val selected = inputData.getNullableStringArray(KEY_SELECTED)?.filterNotNull()?.toSet()
        val size = inputData.getLong(KEY_SIZE, -1)
        val staging = storage.newStagingDirectory()
        val job = currentCoroutineContext().job
        fun open() = uri?.let { applicationContext.contentResolver.openInputStream(it) }
            ?: copy?.inputStream()
            ?: throw IOException("Cannot open the file")
        fun progress(stage: String): (Long) -> Unit {
            val throttle = ProgressThrottle()
            return { read ->
                // Called every few megabytes from blocking reads, which otherwise run to the end of a cancelled import.
                job.ensureActive()
                if (size > 0) {
                    val percent = (read * 100 / size).toInt().coerceIn(0, 100)
                    if (throttle.pass(percent)) {
                        setProgressAsync(workDataOf(KEY_NAME to name, KEY_STAGE to stage, KEY_PERCENT to percent))
                        updateNotificationProgress(stageNotificationId(stage), percent)
                    }
                }
            }
        }
        try {
            var started = System.currentTimeMillis()
            val free = staging.usableSpace
            Log.i(
                TAG,
                "Collection of ${size shr 20} MB, read ${if (uri != null) "in place" else "from a copy"}, " +
                    "${selected?.size ?: "all"} dictionaries chosen",
            )
            val plan = if (CollectionSpace.clearlyEnough(size, free)) {
                Log.i(TAG, "Skipped measuring: ${free shr 20} MB free for a ${size shr 20} MB file")
                CollectionSpacePlan.Uncompressed
            } else {
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CHECK, KEY_PERCENT to 0))
                updateNotificationProgress(NOTIFY_STAGE_CHECK, 0)
                val sizes = open().use { YomitanBackup.measure(it, selected, progress(STAGE_CHECK)) }
                CollectionSpace.plan(sizes, free).also { plan ->
                    Log.i(
                        TAG,
                        "Measured ${sizes.size} dictionaries in ${System.currentTimeMillis() - started} ms: $plan; " +
                            "peak ${CollectionSpace.peakBytes(sizes, compressed = false) shr 20} MB uncompressed, " +
                            "${CollectionSpace.peakBytes(sizes, compressed = true) shr 20} MB compressed, " +
                            "${free shr 20} MB free",
                    )
                }
            }
            if (plan is CollectionSpacePlan.NotEnough) throw NotEnoughSpaceException(plan.neededBytes, plan.freeBytes)
            started = System.currentTimeMillis()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CONVERT, KEY_PERCENT to 0))
            updateNotificationProgress(NOTIFY_STAGE_CONVERT, 0)
            val compress = plan == CollectionSpacePlan.Compressed
            val backup = YomitanBackup(staging, compress)
            val archives = open().use { backup.convert(it, selected, progress(STAGE_CONVERT)) }
            Log.i(TAG, "Wrote ${archives.size} archives in ${System.currentTimeMillis() - started} ms")
            started = System.currentTimeMillis()
            val titles = importEach(archives, backup::titleOf) { index, archive ->
                if (cancelHidden) updateNotification(cancellable = true)
                val percent = index * 100 / archives.size
                updateNotificationProgress(NOTIFY_STAGE_IMPORT_COLLECTION, percent)
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT, KEY_PERCENT to percent))
                importArchive(archive).title
            }
            Log.i(TAG, "Imported ${titles.size} dictionaries in ${System.currentTimeMillis() - started} ms")
            return titles
        } finally {
            staging.deleteRecursively()
            discardInput()
        }
    }

    /** Executes [routes] in order, falling back to the next route only on eligible source errors while online. */
    private suspend fun runRoutedDownload(
        routes: List<DownloadRoute>,
        entry: CatalogEntry?,
        name: String,
    ): List<String> {
        if (routes.isEmpty()) throw IOException("Mirror source is no longer available")
        var lastError: Exception? = null
        for ((index, route) in routes.withIndex()) {
            val hasNext = index + 1 < routes.size
            try {
                return listOf(executeRoute(route, entry, name))
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotEnoughSpaceException) {
                throw e
            } catch (e: Exception) {
                val fallbackEligible = e is IOException || e is IllegalStateException ||
                    (e is DictionaryImportException && route.kind == DownloadRouteKind.ORIGINAL)
                if (!hasNext || imports.isOfflineNow() || imports.networkLost(0L) || !fallbackEligible) {
                    throw e
                }
                Log.w(TAG, "Task $id: route ${route.kind} failed (${e.javaClass.simpleName}); falling back to ${routes[index + 1].kind}")
                lastError = e
            }
        }
        throw checkNotNull(lastError)
    }

    private suspend fun executeRoute(route: DownloadRoute, entry: CatalogEntry?, name: String): String {
        if (!route.url.startsWith(ASSET_URL_PREFIX) && imports.isOfflineNow()) {
            throw OfflineModeException()
        }
        val indexUrl = route.indexUrl
        val resolved = indexUrl?.let { resolveRemoteIndex(it, route.strictMirrorHost) }
        if (indexUrl != null && resolved == null && route.kind == DownloadRouteKind.MIRROR && entry?.mirrorIndexUrl != null) {
            throw IOException("Cannot read mirror index")
        }
        val targetRevision = route.expectedRevision
        val resolvedRevision = resolved?.first
        if (targetRevision != null && resolvedRevision != null && resolvedRevision != targetRevision) {
            throw IOException("Index revision $resolvedRevision does not match requested $targetRevision")
        }
        val targetUrl = resolved?.second ?: route.url
        if (route.strictMirrorHost && !ScreenlateRoutePolicy.isAllowedMirrorUrl(targetUrl, indexUrl ?: route.url)) {
            throw RouteViolationException("Download URL leaves allowed mirror host")
        }
        val expectedSha256 = if (route.kind == DownloadRouteKind.MIRROR && entry?.mirrorIndexUrl != null &&
            entry.mirrorRevision != null && resolvedRevision != entry.mirrorRevision
        ) {
            null
        } else {
            route.expectedSha256
        }
        val expectedSize = if (route.kind == DownloadRouteKind.MIRROR && entry?.mirrorIndexUrl != null &&
            entry.mirrorRevision != null && resolvedRevision != entry.mirrorRevision
        ) {
            null
        } else {
            route.expectedSize
        }
        val client = if (route.strictMirrorHost) {
            ScreenlateRoutePolicy.strictClient(downloadClient, indexUrl ?: route.url)
        } else {
            downloadClient
        }
        val built = entry?.takeIf { it.build != null && it.build != BUILD_FORMS }
        return download(
            url = targetUrl,
            name = name,
            sourceKey = "${route.kind.name}:$targetUrl",
            expectedSha256 = expectedSha256,
            expectedSize = expectedSize,
            client = client,
        ) { file, verifiedByDownload ->
            if (built != null) {
                val effectiveSha256 = expectedSha256 ?: built.sha256
                val effectiveSize = expectedSize ?: built.downloadSize.takeIf { it > 0 }
                val alreadyVerified = verifiedByDownload &&
                    effectiveSha256 == expectedSha256 &&
                    effectiveSize == expectedSize
                buildAndImport(
                    entry = built,
                    source = file,
                    name = name,
                    expectedSha256 = effectiveSha256,
                    expectedSize = effectiveSize,
                    installRoute = route.kind,
                    alreadyVerified = alreadyVerified,
                )
            } else {
                importDownloaded(
                    archive = file,
                    formsOnly = entry?.build == BUILD_FORMS,
                    expectedSha256 = expectedSha256,
                    expectedSize = expectedSize,
                    installRoute = route.kind,
                    alreadyVerified = verifiedByDownload,
                )
            }
        }
    }

    /** `(revision, downloadUrl)` from a Yomitan index file, following moves under [strictMirrorHost] policy, or null. */
    private fun resolveRemoteIndex(indexUrl: String, strictMirrorHost: Boolean): Pair<String?, String?>? =
        fetchRemoteIndex(downloadClient, indexUrl, strictMirrorHost)

    /**
     * Downloads [url] into the task's archive, which [install] gets; returns what [install] returns. The archive stays
     * when the download breaks off ([DownloadBrokeOffException]), so the next run continues it; it is deleted once
     * installed or when the install fails.
     */
    private suspend fun download(
        url: String,
        name: String,
        sourceKey: String = url,
        expectedSha256: String? = null,
        expectedSize: Long? = null,
        client: OkHttpClient = downloadClient,
        install: suspend (File, Boolean) -> String,
    ): String {
        if (url.startsWith(ASSET_URL_PREFIX)) {
            return installAsset(url.removePrefix(ASSET_URL_PREFIX), name) { file -> install(file, false) }
        }
        // Queued by an older version: no archive of its own to continue.
        val archive = inputData.getString(KEY_ARCHIVE)?.let(storage::downloadFile) ?: storage.newArchiveFile()
        val state = storage.downloadState(archive)
        countRunAsStopped()
        val started = System.currentTimeMillis()
        val before = if (archive.exists()) archive.length() else 0L
        Log.i(TAG, "Downloading ${redactUrl(url)}" + if (before > 0) ", ${before shr 10} KB already there" else "")
        val throttle = ProgressThrottle()
        while (true) {
            try {
                ResumableDownload(client).fetch(
                    url = url,
                    file = archive,
                    sidecar = state,
                    sourceKey = sourceKey,
                    expectedSha256 = expectedSha256,
                    expectedSize = expectedSize,
                    isOffline = { imports.isOfflineNow() },
                ) { copied, total ->
                    val percent = if (total > 0) (copied * 100 / total).toInt() else -1
                    if (throttle.pass(percent)) {
                        updateNotificationProgress(NOTIFY_STAGE_DOWNLOAD, percent)
                        setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_DOWNLOAD, KEY_PERCENT to percent))
                    }
                }
                break
            } catch (e: IOException) {
                if (ResumableDownload.isNoSpaceError(e)) {
                    archive.delete()
                    state.delete()
                    throw NotEnoughSpaceException(0L, storage.root.usableSpace)
                }
                if (isFatalDownloadError(e)) throw e
                val failure = failedRead(
                    // Stopped by WorkManager meanwhile, e.g. for the lost network: it runs the task again.
                    ensureActive = { currentCoroutineContext().ensureActive() },
                    networkLost = { imports.networkLost(NETWORK_SETTLE_MS) },
                    awaitNetwork = { imports.awaitNetwork(NETWORK_WAIT_MS) },
                )
                // A lost network is not a break-off of the host: no retry is counted. WorkManager stops the task as the
                // network went; a network back before that continues here, and so does one it does not stop for, as a
                // retry result would wait WorkManager's backoff, which grows with every run.
                val reason = e.javaClass.simpleName
                when (failure) {
                    FailedRead.NETWORK_BACK -> Log.i(TAG, "Task $id: the network went away during the download ($reason) and is back; continues")
                    FailedRead.NO_NETWORK -> Log.i(TAG, "Task $id: the network went away during the download ($reason), none for ${NETWORK_WAIT_MS / 1000} s; tries again")
                    FailedRead.BROKE_OFF -> throw DownloadBrokeOffException(e)
                }
            }
        }
        Log.i(TAG, "Downloaded ${(archive.length() - before) shr 10} KB of ${archive.length() shr 10} KB in ${System.currentTimeMillis() - started} ms")
        try {
            return oneImportAtATime(name) {
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT))
                updateNotificationProgress(NOTIFY_STAGE_INDETERMINATE, -1)
                install(archive, true)
            }
        } finally {
            // WorkManager runs a task it stopped again (the network constraint stops the import too); that run imports
            // the finished download instead of downloading it again.
            if (!isStopped) {
                archive.delete()
                state.delete()
            }
        }
    }

    /** Copies the archive the app carries at [path] in its assets into a new archive file, which [install] gets. */
    private suspend fun installAsset(path: String, name: String, install: suspend (File) -> String): String {
        val archive = storage.newArchiveFile()
        try {
            withContext(Dispatchers.IO) {
                applicationContext.assets.open(path).use { input -> archive.outputStream().use { input.copyTo(it) } }
            }
            Log.i(TAG, "Copied the bundled archive $path, ${archive.length() shr 10} KB")
            return oneImportAtATime(name) {
                setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT))
                updateNotificationProgress(NOTIFY_STAGE_INDETERMINATE, -1)
                install(archive)
            }
        } finally {
            archive.delete()
        }
    }

    /** A download that broke off while the network stayed up: a timeout, a server error. The next run continues it. */
    private class DownloadBrokeOffException(cause: IOException) : IOException(cause) {
        fun reason(): String = cause?.message ?: cause?.javaClass?.simpleName.orEmpty()
    }

    private suspend fun importDownloaded(
        archive: File,
        formsOnly: Boolean,
        expectedSha256: String?,
        expectedSize: Long? = null,
        installRoute: DownloadRouteKind? = null,
        alreadyVerified: Boolean = false,
    ): String {
        if (!alreadyVerified) requireDownloadLengthAndChecksum(archive, expectedSize, expectedSha256)
        val replaces = inputData.getLong(KEY_REPLACE_ID, -1).takeIf { it >= 0 }
        return importArchive(archive, replaces = replaces, formsOnly = formsOnly, installRoute = installRoute).title
    }

    /**
     * Builds the dictionary of [entry] from its checked [source] file and imports it. A frequency dictionary built
     * for a language sorts its results, unless the user chose another one.
     */
    private suspend fun buildAndImport(
        entry: CatalogEntry,
        source: File,
        name: String,
        expectedSha256: String? = entry.sha256,
        expectedSize: Long? = null,
        installRoute: DownloadRouteKind? = null,
        alreadyVerified: Boolean = false,
    ): String {
        val requiredSha256 = requireNotNull(expectedSha256)
        if (!alreadyVerified) requireDownloadLengthAndChecksum(source, expectedSize, requiredSha256)
        setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_CONVERT))
        val archive = storage.newArchiveFile()
        try {
            val started = System.currentTimeMillis()
            val version = requireNotNull(entry.version)
            val words = when (entry.build) {
                BUILD_CORPUS_COUNTS -> CorpusCountsDictionary.build(source, entry.sourceLanguage, version, archive)
                else -> WordfreqDictionary.build(source, entry.sourceLanguage, version, archive)
            }
            Log.i(TAG, "Built ${entry.id}: $words words, ${archive.length() shr 10} KB in ${System.currentTimeMillis() - started} ms")
            currentCoroutineContext().ensureActive()
            setProgress(workDataOf(KEY_NAME to name, KEY_STAGE to STAGE_IMPORT))
            val replaces = inputData.getLong(KEY_REPLACE_ID, -1).takeIf { it >= 0 }
            val dictionary = importArchive(archive, replaces = replaces, installRoute = installRoute)
            if (dictionary.kind == DictionaryKind.FREQUENCY) {
                Language.withDictionaries(entry.sourceLanguage).forEach { repository.preferSortDictionary(it, dictionary.id) }
            }
            return dictionary.title
        } finally {
            archive.delete()
        }
    }

    /**
     * [DictionaryRepository.import] whose notification has no Cancel while the dictionary is registered: a cancel then
     * comes too late, and the dictionary would be installed anyway. The task's next import shows Cancel again.
     */
    private suspend fun importArchive(
        archive: File,
        isBundled: Boolean = false,
        replaces: Long? = null,
        formsOnly: Boolean = false,
        installRoute: DownloadRouteKind? = null,
    ): DictionaryEntity {
        if (cancelHidden) updateNotification(cancellable = true)
        return repository.import(archive, isBundled, replaces, catalogEntries, formsOnly, installRoute, onRegister = { updateNotification(cancellable = false) })
    }

    private suspend fun updateNotification(cancellable: Boolean) {
        cancelHidden = !cancellable
        try {
            setForeground(foregroundInfo(shownName(), cancellable, lastNotificationPercent))
            foregroundStarted = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Task $id: updating its notification failed: ${e.javaClass.simpleName}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateNotificationProgress(stage: Int, percent: Int) {
        lastNotificationPercent = if (percent in 0..100) percent else -1
        if (!foregroundStarted) return
        if (!notificationThrottle.shouldNotify(stage, percent)) return
        val manager = NotificationManagerCompat.from(applicationContext)
        if (!manager.areNotificationsEnabled()) return
        val chain = tags.tagValue(DictionaryImports.CHAIN_TAG_PREFIX)?.toIntOrNull() ?: 0
        runCatching {
            manager.notify(NOTIFICATION_ID + chain, buildNotification(shownName(), !cancelHidden, lastNotificationPercent))
        }
    }

    private fun stageNotificationId(stage: String): Int = when (stage) {
        STAGE_DOWNLOAD -> NOTIFY_STAGE_DOWNLOAD
        STAGE_CHECK -> NOTIFY_STAGE_CHECK
        STAGE_CONVERT -> NOTIFY_STAGE_CONVERT
        STAGE_IMPORT -> NOTIFY_STAGE_IMPORT_COLLECTION
        else -> NOTIFY_STAGE_INDETERMINATE
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(shownName())

    private fun shownName(): String =
        shownImportName(inputData.getString(KEY_NAME).orEmpty(), inputData.getString(KEY_ENTRY_ID), catalogEntries)

    private fun foregroundInfo(name: String, cancellable: Boolean = true, percent: Int = -1): ForegroundInfo {
        val notification = buildNotification(name, cancellable, percent)
        // One notification per chain: two tasks run at a time.
        val chain = tags.tagValue(DictionaryImports.CHAIN_TAG_PREFIX)?.toIntOrNull() ?: 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID + chain, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID + chain, notification)
        }
    }

    private fun buildNotification(name: String, cancellable: Boolean, percent: Int): android.app.Notification {
        if (!channelCreated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.dictionary_import_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            channelCreated = true
        }
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dictionary_import)
            .setContentTitle(applicationContext.getString(R.string.dictionary_import_notification))
            .setContentText(name)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply {
                if (cancellable) addAction(0, applicationContext.getString(R.string.dictionary_import_cancel), cancelIntent)
            }
        if (percent in 0..100) {
            builder.setProgress(100, percent, false).setSubText("$percent%")
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        const val KEY_SOURCE = "source"
        const val KEY_NAME = "name"
        const val KEY_PATH = "path"
        const val KEY_URL = "url"
        const val KEY_INDEX_URL = "index_url"
        const val KEY_REPLACE_ID = "replace_id"
        const val KEY_ALLOW_ROUTE_FALLBACK = "allow_route_fallback"
        const val KEY_ROUTE = "route"
        const val KEY_EXPECTED_SHA256 = "expected_sha256"
        const val KEY_EXPECTED_SIZE = "expected_size"
        const val KEY_EXPECTED_REVISION = "expected_revision"

        /** The file name of a download's archive in the downloads directory, kept across the task's runs. */
        const val KEY_ARCHIVE = "archive"
        const val KEY_DELETE_FILE = "delete_file"
        const val KEY_TITLES = "titles"

        /** The catalog entry of a model download. */
        const val KEY_ENTRY_ID = "entry_id"
        const val KEY_ERROR = "error"

        /** Output of an import the app died during twice; see [MAX_RUN_ATTEMPTS]. */
        const val KEY_INTERRUPTED = "interrupted"

        /** Output of an interrupted bundled install: none runs until [BundledDictionaries.resumeInstall]. */
        const val KEY_PAUSED = "paused"

        /** Output of an import the user cancelled. */
        const val KEY_CANCELLED = "cancelled"

        /** Output of a download that stopped: it holds the input [DictionaryImports.resume] queues again. */
        const val KEY_RESUMABLE = "resumable"

        /** Output of a download that broke off, as opposed to one whose import failed. */
        const val KEY_DOWNLOAD_STOPPED = "download_stopped"

        /** Output of a download stopped because the connection broke off ([MAX_RETRIES] times), not by the server. */
        const val KEY_CONNECTION_LOST = "connection_lost"

        /** Input of a download queued again after it broke off: its retry number; see [DictionaryImports.requeue]. */
        const val KEY_RETRIES = "retries"

        /** Output of a download that broke off and was queued again as a new task. */
        const val KEY_REQUEUED = "requeued"
        const val KEY_STAGE = "stage"
        const val KEY_PERCENT = "percent"
        const val KEY_URI = "uri"
        const val KEY_SELECTED = "selected"
        const val KEY_SIZE = "size"
        const val KEY_NEEDED_BYTES = "needed_bytes"
        const val KEY_FREE_BYTES = "free_bytes"

        const val SOURCE_BUNDLED = "bundled"
        const val SOURCE_FILE = "file"
        const val SOURCE_URL = "url"
        const val SOURCE_YOMITAN_BACKUP = "yomitan_backup"
        const val SOURCE_MODEL = "model"

        const val STAGE_DOWNLOAD = "download"
        const val STAGE_IMPORT = "import"
        const val STAGE_CONVERT = "convert"
        const val STAGE_CHECK = "check"

        /** A task waiting for another task's import; see [DictionaryImports.importing]. */
        const val STAGE_WAIT = "wait"

        private const val TAG = "DictionaryImport"
        private const val CHANNEL_ID = "dictionary_imports"
        private const val NOTIFICATION_ID = 1001
        private const val NOTIFY_STAGE_INDETERMINATE = 0
        private const val NOTIFY_STAGE_DOWNLOAD = 1
        private const val NOTIFY_STAGE_CHECK = 2
        private const val NOTIFY_STAGE_CONVERT = 3
        private const val NOTIFY_STAGE_IMPORT_COLLECTION = 4
        private const val MAX_ERROR_LENGTH = 2000

        /** Runs of one import: the first, and one more after the app died during it (owner). */
        private const val MAX_RUN_ATTEMPTS = 2

        /**
         * Automatic retries of a download that broke off, each queued at the end ([DictionaryImports.requeue]), after
         * which it waits for the user (owner).
         */
        const val MAX_RETRIES = 3

        /** How long after a download broke off the network may still go, which makes it a wait for the network. */
        private const val NETWORK_SETTLE_MS = 3_000L

        /**
         * How long a download whose network went waits for it before it tries again, in its run; WorkManager normally
         * stops the task first and runs it again once a network is up.
         */
        private const val NETWORK_WAIT_MS = 15_000L

        /** What follows a stop by WorkManager for [reason] (`WorkInfo.STOP_REASON_*`), for the log. */
        fun afterStop(reason: Int): String = when (reason) {
            WorkInfo.STOP_REASON_CANCELLED_BY_APP -> "cancelled"
            WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY -> "waits for a network, then runs again"
            else -> "runs again later"
        }

        /**
         * Earlier runs of a task the app died in: WorkManager's [runAttemptCount] less the runs the system [stops]
         * ([DictionaryImports.markStopped]), which WorkManager counts as well.
         */
        fun interruptions(runAttemptCount: Int, stops: Int): Int = (runAttemptCount - stops).coerceAtLeast(0)
    }
}

/** What a failed read of a download was; see [failedRead]. */
internal enum class FailedRead {
    /** The network went and came back: the download continues at once. */
    NETWORK_BACK,

    /** The network went and did not come back within the wait: the download tries again. */
    NO_NETWORK,

    /** The network stayed up: a timeout, a server error. The download is queued again or stops. */
    BROKE_OFF,
}

/**
 * Tells a lost network from a download that broke off, after a failed read. [ensureActive] throws when WorkManager
 * stopped the task meanwhile; [networkLost] says whether the network is gone now or a moment later (a read may fail
 * just before the system notices); [awaitNetwork] waits a while for the network and says whether it came back.
 */
internal suspend fun failedRead(
    ensureActive: suspend () -> Unit,
    networkLost: suspend () -> Boolean,
    awaitNetwork: suspend () -> Boolean,
): FailedRead {
    ensureActive()
    return when {
        !networkLost() -> FailedRead.BROKE_OFF
        awaitNetwork() -> FailedRead.NETWORK_BACK
        else -> FailedRead.NO_NETWORK
    }
}

/**
 * Imports [archives] in order and deletes each one afterwards. A dictionary that fails does not keep the others out:
 * the failures are thrown together at the end, each named by [titleOf].
 */
internal suspend fun importEach(
    archives: List<File>,
    titleOf: (File) -> String?,
    import: suspend (index: Int, archive: File) -> String,
): List<String> {
    val failures = mutableListOf<String>()
    val titles = archives.mapIndexedNotNull { index, archive ->
        try {
            import(index, archive)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DictionaryImport", "A dictionary of the collection failed", e)
            failures += "${titleOf(archive) ?: archive.name}: ${e.message ?: e.javaClass.simpleName}"
            null
        } finally {
            archive.delete()
        }
    }
    if (failures.isNotEmpty()) throw DictionaryImportException(failures.joinToString("; "))
    return titles
}

/** Reads `(revision, downloadUrl)` from [indexUrl], following one `indexUrl` move while enforcing [strictMirrorHost]. */
internal fun fetchRemoteIndex(
    baseClient: OkHttpClient,
    indexUrl: String,
    strictMirrorHost: Boolean,
): Pair<String?, String?>? {
    val client = if (strictMirrorHost) ScreenlateRoutePolicy.strictClient(baseClient, indexUrl) else baseClient
    fun fetchOne(url: String): Pair<String?, Pair<String?, String?>?>? {
        if (strictMirrorHost && !ScreenlateRoutePolicy.isAllowedMirrorUrl(url, indexUrl)) {
            throw RouteViolationException("Blocked index move off mirror route")
        }
        return client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w("DictionaryImport", "Cannot read ${redactUrl(url)}: HTTP ${response.code}")
                return null
            }
            if (ResumableDownload.isHtmlContentType(response.header("Content-Type"))) {
                Log.w("DictionaryImport", "HTML response reading index ${redactUrl(url)}")
                return null
            }
            val obj = Json.parseToJsonElement(response.body.string()).jsonObject
            val rev = obj["revision"]?.jsonPrimitive?.contentOrNull
            val dl = obj["downloadUrl"]?.jsonPrimitive?.contentOrNull
            val moved = obj["indexUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != url }
            moved to (rev to dl)
        }
    }
    return try {
        val first = fetchOne(indexUrl) ?: return null
        val moved = first.first ?: return first.second
        try {
            fetchOne(moved)?.second ?: first.second
        } catch (e: RouteViolationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DictionaryImport", "Cannot read moved index ${redactUrl(moved)}", e.redacted())
            first.second
        }
    } catch (e: RouteViolationException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("DictionaryImport", "Cannot read ${redactUrl(indexUrl)}", e.redacted())
        null
    }
}

/** Throws [IOException] when [expectedSha256] is given and [file] does not match it. */
internal fun requireDownloadChecksum(file: File, expectedSha256: String?) {
    if (expectedSha256 != null && !WordfreqDictionary.hasChecksum(file, expectedSha256)) {
        throw IOException("The downloaded file does not match its checksum")
    }
}

/** Whether [error] must abort a resumable download rather than waiting/retrying as a transient loss. */
internal fun isFatalDownloadError(error: IOException): Boolean =
    error is ResumableDownload.FinalStatusException ||
        error is RouteViolationException ||
        error is OfflineModeException

/** Verifies optional expected byte [expectedSize] and SHA-256 [expectedSha256] before import or activation. */
internal fun requireDownloadLengthAndChecksum(file: File, expectedSize: Long?, expectedSha256: String?) {
    if (expectedSize != null && expectedSize > 0 && file.length() != expectedSize) {
        throw IOException("The downloaded file size (${file.length()}) does not match expected $expectedSize bytes")
    }
    requireDownloadChecksum(file, expectedSha256)
}

/** Plans download routes from worker [inputData], locking replacement tasks to their recorded [existingRoute]. */
internal fun planRoutesForTask(
    inputData: Data,
    entry: CatalogEntry?,
    existingRoute: DownloadRouteKind?,
    preference: DownloadSourcePreference,
): List<DownloadRoute> {
    val replaces = inputData.getLong(DictionaryImportWorker.KEY_REPLACE_ID, -1L).takeIf { it >= 0 }
    val allowRouteFallback = inputData.getBoolean(DictionaryImportWorker.KEY_ALLOW_ROUTE_FALLBACK, false)
    val explicitRoute = inputData.getString(DictionaryImportWorker.KEY_ROUTE)?.let { raw ->
        DownloadRouteKind.entries.firstOrNull { it.name == raw }
    }
    return planDownloadRoutes(
        entry = entry,
        fallbackUrl = requireNotNull(inputData.getString(DictionaryImportWorker.KEY_URL)),
        fallbackIndexUrl = inputData.getString(DictionaryImportWorker.KEY_INDEX_URL),
        preference = preference,
        pinnedSha256 = inputData.getString(DictionaryImportWorker.KEY_EXPECTED_SHA256),
        pinnedSize = inputData.getLong(DictionaryImportWorker.KEY_EXPECTED_SIZE, -1L).takeIf { it > 0 },
        preferredRoute = existingRoute ?: explicitRoute,
        requiredRevision = inputData.getString(DictionaryImportWorker.KEY_EXPECTED_REVISION),
        lockRoute = !allowRouteFallback && (existingRoute != null || (replaces != null && explicitRoute != null)),
    )
}
