package com.vpr.screenlate.audio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.audio.OfflineAudioImport
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import dagger.hilt.android.qualifiers.ApplicationContext
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OfflineAudioQueueError(
    val kind: Kind,
    val language: Language,
    val id: String = UUID.randomUUID().toString(),
) {
    enum class Kind { FILE, DOWNLOAD, DUPLICATE, INVALID, REMOVE }
}

enum class OfflineAudioHeaderCheck { SUPPORTED, UNSUPPORTED, UNREADABLE }

data class PickedFileMeta(val displayName: String?, val size: Long?)

@Singleton
class OfflineAudioWork @Inject constructor(
    @ApplicationContext private val context: Context,
    private val collections: OfflineAudioCollections,
    val catalog: OfflineAudioCatalog,
    private val profiles: LanguageProfiles,
) {
    private val manager = WorkManager.getInstance(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val grants = context.getSharedPreferences("offline-audio-grants", Context.MODE_PRIVATE)
    private val dismissedFailure = MutableStateFlow(grants.getString(DISMISSED_FAILURE, null))
    private val running = ConcurrentHashMap<UUID, CompletableDeferred<Unit>>()
    private val _queueError = MutableStateFlow<OfflineAudioQueueError?>(null)
    val queueError = _queueError.asStateFlow()
    val installed = collections.installed

    private val work = manager.getWorkInfosForUniqueWorkFlow(OfflineAudioWorker.WORK)
    val current = combine(work, dismissedFailure) { jobs, dismissed ->
        jobs.firstOrNull { !it.state.isFinished } ?: jobs.firstOrNull()?.takeUnless { it.id.toString() == dismissed }
    }


    private val grantObserver by lazy {
        scope.launch {
            collectOfflineAudioGrantReconciliation(work) {
                lock.withLock {
                    // The observed snapshot can predate an enqueue or cancel that held the mutex.
                    val currentJobs = manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).await()
                    val recorded = grants.all.filterKeys { it != DISMISSED_FAILURE }
                        .mapNotNull { (id, value) -> (value as? String)?.let { id to it } }.toMap()
                    val finishedIds = reconcileOfflineAudioGrants(
                        currentJobs = currentJobs,
                        recordedGrants = recorded,
                        awaitRunning = { running[it]?.await() },
                        deletePartial = { OfflineAudioWorker.deleteDownloadPartial(context, it) },
                        releasePermission = { releaseAudioImportPermission(context.contentResolver, it) },
                    )
                    if (finishedIds.isNotEmpty()) {
                        val edit = grants.edit()
                        finishedIds.forEach(edit::remove)
                        edit.apply()
                    }
                }
            }
        }
    }

    init {
        observeGrants()
        scope.launch { runCatching { collections.refresh() } }
        scope.launch { runCatching { catalog.loadBundled() } }
    }

    fun observeGrants() { grantObserver }

    suspend fun enqueue(uri: Uri, language: Language, replaces: String?) = withContext(Dispatchers.IO) {
        observeGrants()
        val initialSize = fileMeta(uri).size ?: 0L
        lock.withLock {
            val request = OneTimeWorkRequestBuilder<OfflineAudioWorker>()
                .addTag(OfflineAudioWorker.languageTag(language))
                .setInputData(
                    workDataOf(
                        OfflineAudioWorker.URI to uri.toString(),
                        OfflineAudioWorker.LANGUAGE to language.code,
                        OfflineAudioWorker.REPLACES to replaces,
                        OfflineAudioWorker.TOTAL to initialSize,
                    ),
                ).build()
            val resolver = context.contentResolver
            val uriValue = uri.toString()
            try {
                if (language !in profiles.current().turnedOn) {
                    _queueError.value = OfflineAudioQueueError(OfflineAudioQueueError.Kind.FILE, language)
                    return@withLock
                }
                if (!readyToQueue()) return@withLock
                _queueError.value = null
                var newlyAcquired = false
                enqueueOfflineAudioImport(
                    recordGrant = {
                        val alreadyHeld = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                        val managed = uriValue in grants.all.values
                        if (!alreadyHeld) {
                            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            newlyAcquired = true
                        }
                        if ((newlyAcquired || managed) && !grants.edit().putString(request.id.toString(), uriValue).commit()) {
                            throw IllegalStateException("Cannot record audio import")
                        }
                    },
                    enqueue = {
                        manager.enqueueUniqueWork(OfflineAudioWorker.WORK, ExistingWorkPolicy.REPLACE, request).result.await()
                    },
                    rollbackGrant = {
                        grants.edit().remove(request.id.toString()).apply()
                        if (newlyAcquired) releaseAudioImportPermission(resolver, uriValue)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _queueError.value = OfflineAudioQueueError(OfflineAudioQueueError.Kind.FILE, language)
            }
        }
    }

    suspend fun download(pack: CatalogAudioPack, replaces: String?) = withContext(Dispatchers.IO) {
        observeGrants()
        lock.withLock {
            try {
                if (pack.language !in profiles.current().turnedOn) {
                    _queueError.value = OfflineAudioQueueError(OfflineAudioQueueError.Kind.DOWNLOAD, pack.language)
                    return@withLock
                }
                if (!readyToQueue()) return@withLock
                _queueError.value = null
                val request = OneTimeWorkRequestBuilder<OfflineAudioWorker>()
                    .addTag(OfflineAudioWorker.DOWNLOAD_TAG)
                    .addTag(OfflineAudioWorker.languageTag(pack.language))
                    .addTag(OfflineAudioWorker.packTag(pack.id))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .setInputData(workDataOf(
                        OfflineAudioWorker.PACK to Json.encodeToString(pack),
                        OfflineAudioWorker.LANGUAGE to pack.language.code,
                        OfflineAudioWorker.REPLACES to replaces,
                    )).build()
                manager.enqueueUniqueWork(OfflineAudioWorker.WORK, ExistingWorkPolicy.REPLACE, request).result.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _queueError.value = OfflineAudioQueueError(OfflineAudioQueueError.Kind.DOWNLOAD, pack.language)
            }
        }
    }

    fun cancel(id: UUID) {
        scope.launch {
            try {
                lock.withLock {
                    val job = manager.getWorkInfoById(id).await() ?: return@withLock
                    if (!job.state.isFinished) cancelAndClean(job)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cancelling offline audio failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Dismisses this offline-audio failure without pruning other features' WorkManager history. */
    fun dismissFailed(id: UUID?) {
        _queueError.value = null
        if (id == null) return
        val value = id.toString()
        grants.edit().putString(DISMISSED_FAILURE, value).apply()
        dismissedFailure.value = value
    }

    suspend fun cleanupOrphans() = withContext(Dispatchers.IO) {
        lock.withLock {
            val jobs = manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).await()
            val downloads = jobs.filter { !it.state.isFinished && it.constraints.requiredNetworkType != NetworkType.NOT_REQUIRED }
            val packIds = downloads.mapNotNull { OfflineAudioWorker.packIdFromTags(it.tags) }
            // Older queued downloads lack a pack tag. Their resumable files cannot be identified safely.
            if (downloads.size != packIds.size) return@withLock
            jobs.filter { it.state.isFinished }.forEach { running[it.id]?.await() }
            OfflineAudioWorker.cleanupOrphanedDownloads(context, packIds.toSet())
        }
    }

    internal suspend fun runWorker(id: UUID, block: suspend () -> ListenableWorker.Result): ListenableWorker.Result {
        val finished = CompletableDeferred<Unit>()
        running[id] = finished
        try {
            // A cancellation can mark the database row finished before doWork starts.
            if (manager.getWorkInfoById(id).await()?.state != WorkInfo.State.RUNNING) {
                return ListenableWorker.Result.failure()
            }
            return block()
        } finally {
            finished.complete(Unit)
            running.remove(id, finished)
        }
    }

    /** Whether an unfinished offline-audio download or import job is active for [language]. */
    suspend fun hasActiveForLanguage(language: Language): Boolean = withContext(Dispatchers.IO) {
        val tag = OfflineAudioWorker.languageTag(language)
        workInfosOrEmpty().any { !it.state.isFinished && tag in it.tags }
    }

    /** Cancels any active offline-audio job for [language] and awaits its completion. */
    suspend fun cancelForLanguage(language: Language) = withContext(Dispatchers.IO) {
        val tag = OfflineAudioWorker.languageTag(language)
        lock.withLock {
            workInfosOrEmpty().filter { tag in it.tags }.forEach { cancelAndClean(it) }
        }
    }

    /** Cancels any active network download job (used when Forced Offline Mode turns on). */
    suspend fun cancelDownloads() = withContext(Dispatchers.IO) {
        lock.withLock {
            workInfosOrEmpty()
                .filter { !it.state.isFinished && it.constraints.requiredNetworkType != NetworkType.NOT_REQUIRED }
                .forEach { cancelAndClean(it) }
        }
    }

    private suspend fun workInfosOrEmpty(): List<WorkInfo> = try {
        manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).await()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun cancelAndClean(job: WorkInfo) {
        if (!job.state.isFinished) manager.cancelWorkById(job.id).result.await()
        running[job.id]?.await()
        OfflineAudioWorker.packIdFromTags(job.tags)?.let { OfflineAudioWorker.deleteDownloadPartial(context, it) }
    }

    private suspend fun readyToQueue(): Boolean {
        val jobs = manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).await()
        if (jobs.any { !it.state.isFinished }) return false
        jobs.filter { it.state == WorkInfo.State.CANCELLED || it.state == WorkInfo.State.FAILED }
            .forEach { cancelAndClean(it) }
        return true
    }

    suspend fun remove(id: String) {
        collections.remove(id)
    }

    fun reportError(kind: OfflineAudioQueueError.Kind, language: Language) {
        _queueError.value = OfflineAudioQueueError(kind, language)
        scope.launch {
            val tag = OfflineAudioWorker.languageTag(language)
            val staleFailed = workInfosOrEmpty()
                .firstOrNull { it.state == WorkInfo.State.FAILED && tag in it.tags }
            if (staleFailed != null) {
                val value = staleFailed.id.toString()
                grants.edit().putString(DISMISSED_FAILURE, value).apply()
                dismissedFailure.value = value
            }
        }
    }

    suspend fun checkSupportedHeader(uri: Uri): OfflineAudioHeaderCheck = withContext(Dispatchers.IO) {
        try {
            val supported = context.contentResolver.openInputStream(uri)?.use { stream ->
                OfflineAudioImport.isSupportedHeader(stream)
            } ?: return@withContext OfflineAudioHeaderCheck.UNREADABLE
            if (supported) OfflineAudioHeaderCheck.SUPPORTED else OfflineAudioHeaderCheck.UNSUPPORTED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            OfflineAudioHeaderCheck.UNREADABLE
        }
    }

    suspend fun fileMeta(uri: Uri): PickedFileMeta = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use PickedFileMeta(null, null)
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    .takeIf { it >= 0 }?.let(cursor::getString)?.takeIf(String::isNotBlank)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                    .takeIf { it >= 0 && !cursor.isNull(it) }?.let(cursor::getLong)?.takeIf { it > 0L }
                PickedFileMeta(name, size)
            }
        }.getOrNull() ?: PickedFileMeta(null, null)
    }

    suspend fun matchesSha256(uri: Uri, expectedSha256: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                sha256Stream(stream).equals(expectedSha256, ignoreCase = true)
            } ?: false
        }.getOrDefault(false)
    }

    private companion object {
        const val TAG = "OfflineAudioWork"
        const val DISMISSED_FAILURE = "dismissed-failure"
        private val DIRECT_EXECUTOR = Executor { it.run() }

        private suspend fun <T> ListenableFuture<T>.await(): T {
            if (isDone) {
                return try {
                    get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }
            return suspendCancellableCoroutine { cont ->
                addListener(
                    {
                        try {
                            cont.resume(get())
                        } catch (e: ExecutionException) {
                            cont.resumeWithException(e.cause ?: e)
                        } catch (t: Throwable) {
                            cont.resumeWithException(t)
                        }
                    },
                    DIRECT_EXECUTOR,
                )
                cont.invokeOnCancellation { cancel(false) }
            }
        }
    }
}

/** Keeps the recorded grant until WorkManager confirms whether it accepted the import. */
internal suspend fun enqueueOfflineAudioImport(
    recordGrant: () -> Unit,
    enqueue: suspend () -> Unit,
    rollbackGrant: () -> Unit,
) {
    currentCoroutineContext().ensureActive()
    // Canceling the caller's wait does not cancel WorkManager's queued database operation.
    withContext(NonCancellable) {
        try {
            recordGrant()
            enqueue()
        } catch (error: Exception) {
            rollbackGrant()
            throw error
        }
    }
}

internal fun offlineAudioGrantChanges(work: Flow<List<WorkInfo>>) = work
    .map { jobs -> jobs.mapTo(hashSetOf()) { Triple(it.id, it.state, it.tags) } }
    .distinctUntilChanged()

internal suspend fun collectOfflineAudioGrantReconciliation(
    work: Flow<List<WorkInfo>>,
    retryDelayMs: Long = 1_000L,
    reconcile: suspend () -> Unit,
) {
    offlineAudioGrantChanges(work).onEach {
        reconcile()
    }.retryWhen { error, _ ->
        if (error !is Exception || error is CancellationException) return@retryWhen false
        // A failed read must retry even when the jobs have no further state changes.
        delay(retryDelayMs)
        true
    }.collect {}
}

/**
 * Deletes partials for finished/cancelled packs no longer owned by an active job and releases URI grants that no
 * remaining active job references. Returns the finished grant record keys to remove from preferences.
 */
internal suspend fun reconcileOfflineAudioGrants(
    currentJobs: List<WorkInfo>,
    recordedGrants: Map<String, String>,
    awaitRunning: suspend (UUID) -> Unit,
    deletePartial: (String) -> Unit,
    releasePermission: (String) -> Unit,
): Set<String> {
    val activePacks = currentJobs.filterNot { it.state.isFinished }
        .mapNotNullTo(mutableSetOf()) { OfflineAudioWorker.packIdFromTags(it.tags) }
    currentJobs.filter { it.state == WorkInfo.State.CANCELLED || it.state == WorkInfo.State.FAILED }
        .forEach { job ->
            awaitRunning(job.id)
            val pack = OfflineAudioWorker.packIdFromTags(job.tags)
            if (pack != null && pack !in activePacks) deletePartial(pack)
        }
    if (recordedGrants.isEmpty()) return emptySet()
    val active = currentJobs.filterNot { it.state.isFinished }.mapTo(mutableSetOf()) { it.id.toString() }
    val inUse = recordedGrants.filterKeys { it in active }.values.toSet()
    val finished = recordedGrants.filterKeys { it !in active }
    finished.values.toSet().filterNot { it in inUse }.forEach(releasePermission)
    return finished.keys
}
