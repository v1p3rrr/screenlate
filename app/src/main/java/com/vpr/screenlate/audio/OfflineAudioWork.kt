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
import kotlinx.coroutines.CancellationException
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


    private val grantObserver by lazy {
        scope.launch {
            work.collect {
                lock.withLock {
                    val recorded = grants.all.mapNotNull { (id, value) -> (value as? String)?.let { id to it } }.toMap()
                    if (recorded.isEmpty()) return@withLock
                    val active = try {
                        manager.getWorkInfosForUniqueWork(OfflineAudioWorker.WORK).get()
                            .filterNot { it.state.isFinished }.mapTo(mutableSetOf()) { it.id.toString() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        return@withLock
                    }
                    val inUse = recorded.filterKeys { it in active }.values.toSet()
                    val finished = recorded.filterKeys { it !in active }
                    finished.values.toSet().filterNot { it in inUse }.forEach { uri ->
                        releaseAudioImportPermission(context.contentResolver, uri)
                    }
                    val edit = grants.edit()
                    finished.keys.forEach(edit::remove)
                    edit.apply()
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
            val resolver = context.contentResolver
            val uriValue = uri.toString()
            val alreadyHeld = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            val managed = uriValue in grants.all.values
            var newlyAcquired = false
            try {
                if (!alreadyHeld) {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    newlyAcquired = true
                }
                if ((newlyAcquired || managed) && !grants.edit().putString(request.id.toString(), uriValue).commit()) {
                    throw IllegalStateException("Cannot record audio import")
                }
                manager.enqueueUniqueWork(OfflineAudioWorker.WORK, ExistingWorkPolicy.REPLACE, request).result.get()
            } catch (e: Exception) {
                grants.edit().remove(request.id.toString()).apply()
                if (newlyAcquired) releaseAudioImportPermission(resolver, uriValue)
                if (e is CancellationException) throw e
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
