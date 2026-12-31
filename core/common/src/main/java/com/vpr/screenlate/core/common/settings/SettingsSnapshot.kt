package com.vpr.screenlate.core.common.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The settings store with the settings as last read kept at hand, so a screen draws its first frame with the user's
 * values instead of defaults that change a moment later. Reads and writes go through [delegate], and [snapshot] is
 * always updated before [data] emits the new preferences to downstream collectors.
 */
internal class SnapshotDataStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> by delegate {
    private sealed interface SnapshotState {
        data object Loading : SnapshotState
        data class Loaded(val prefs: Preferences) : SnapshotState
        data class Failed(val error: Throwable) : SnapshotState
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val mutableSnapshot = MutableStateFlow<Preferences?>(null)
    private val state = MutableStateFlow<SnapshotState>(SnapshotState.Loading)

    val snapshot: StateFlow<Preferences?> = mutableSnapshot.asStateFlow()

    override val data: Flow<Preferences> = flow {
        if (state.value !is SnapshotState.Loaded) ensureLoaded()
        state.collect { current ->
            when (current) {
                is SnapshotState.Loaded -> emit(current.prefs)
                is SnapshotState.Failed -> throw current.error
                SnapshotState.Loading -> Unit
            }
        }
    }

    init {
        scope.launch { ensureLoaded() }
    }

    private suspend fun ensureLoaded() {
        if (state.value is SnapshotState.Loaded) return
        writeMutex.withLock {
            if (state.value is SnapshotState.Loaded) return
            try {
                val initial = delegate.data.first()
                mutableSnapshot.value = initial
                state.value = SnapshotState.Loaded(initial)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                state.value = SnapshotState.Failed(t)
            }
        }
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        writeMutex.withLock {
            try {
                val updated = delegate.updateData(transform)
                mutableSnapshot.value = updated
                state.value = SnapshotState.Loaded(updated)
                updated
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    val synced = if (t is CancellationException) {
                        // The caller can stop awaiting while DataStore's actor is still committing this write.
                        // Queue an unchanged update behind it so the snapshot reads the completed transaction.
                        runCatching { delegate.updateData { it } }.getOrNull()
                    } else {
                        runCatching { delegate.data.first() }.getOrNull()
                    }
                    synced?.let {
                        mutableSnapshot.value = synced
                        state.value = SnapshotState.Loaded(synced)
                    }
                }
                throw t
            }
        }
}

/** The settings as last read; null before the first read after the app started, or for a store without a snapshot. */
fun DataStore<Preferences>.snapshot(): Preferences? = (this as? SnapshotDataStore)?.snapshot?.value

/** [read] applied to the settings as last read ([snapshot]); null before the first read. */
fun <T> DataStore<Preferences>.cached(read: (Preferences) -> T): T? = snapshot()?.let(read)
