package com.vpr.screenlate.audio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.common.Language
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Singleton
class OfflineAudioWork @Inject constructor(
    @ApplicationContext private val context: Context,
    private val collections: OfflineAudioCollections,
    val catalog: OfflineAudioCatalog,
) {
    private val manager = WorkManager.getInstance(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val grants = context.getSharedPreferences("offline-audio-grants", Context.MODE_PRIVATE)
    private val _queueError = MutableStateFlow(false)
    val queueError = _queueError.asStateFlow()
    val installed = collections.installed

    private val work = manager.getWorkInfosForUniqueWorkFlow(OfflineAudioWorker.WORK)
    val current = work.map { jobs ->
        jobs.firstOrNull { !it.state.isFinished } ?: jobs.firstOrNull()
    }

    init {
        scope.launch { runCatching { collections.refresh() } }
        scope.launch { runCatching { catalog.loadBundled() } }
        scope.launch {
            work.collect { jobs ->
                lock.withLock {
                    val active = jobs.filterNot { it.state.isFinished }.mapTo(mutableSetOf()) { it.id.toString() }
                    for ((job, uri) in grants.all) {
                        if (job !in active && uri is String) {
                            releaseAudioImportPermission(context.contentResolver, uri)
                            grants.edit().remove(job).apply()
                        }
                    }
                }
            }
        }
    }

    suspend fun enqueue(uri: Uri, language: Language, replaces: String?) = withContext(Dispatchers.IO) {
        lock.withLock {
            _queueError.value = false
            if (manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).get().any { !it.state.isFinished }) {
                return@withLock
            }
            val request = OneTimeWorkRequestBuilder<OfflineAudioWorker>().setInputData(
                workDataOf(
                    OfflineAudioWorker.URI to uri.toString(),
                    OfflineAudioWorker.LANGUAGE to language.code,
                    OfflineAudioWorker.REPLACES to replaces,
                ),
            ).build()
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!grants.edit().putString(request.id.toString(), uri.toString()).commit()) {
                    throw IllegalStateException("Cannot record audio import")
                }
                manager.enqueueUniqueWork(OfflineAudioWorker.WORK, ExistingWorkPolicy.REPLACE, request).result.get()
            } catch (_: Exception) {
                grants.edit().remove(request.id.toString()).apply()
                releaseAudioImportPermission(context.contentResolver, uri.toString())
                _queueError.value = true
            }
        }
    }

    suspend fun download(pack: CatalogAudioPack, replaces: String?) = withContext(Dispatchers.IO) {
        lock.withLock {
            _queueError.value = false
            if (manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).get().any { !it.state.isFinished }) {
                return@withLock
            }
            val request = OneTimeWorkRequestBuilder<OfflineAudioWorker>()
                .addTag(OfflineAudioWorker.DOWNLOAD_TAG)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(
                    OfflineAudioWorker.PACK to Json.encodeToString(pack),
                    OfflineAudioWorker.LANGUAGE to pack.language.code,
                    OfflineAudioWorker.REPLACES to replaces,
                )).build()
            try {
                manager.enqueueUniqueWork(OfflineAudioWorker.WORK, ExistingWorkPolicy.REPLACE, request).result.get()
            } catch (_: Exception) {
                _queueError.value = true
            }
        }
    }

    fun cancel(id: UUID) {
        manager.cancelWorkById(id)
    }

    suspend fun remove(id: String) {
        collections.remove(id)
    }
}
