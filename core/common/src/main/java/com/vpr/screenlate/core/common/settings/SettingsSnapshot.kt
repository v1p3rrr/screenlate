package com.vpr.screenlate.core.common.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The settings store with the settings as last read kept at hand, so a screen draws its first frame with the user's
 * values instead of defaults that change a moment later. Reads and writes go to [delegate] unchanged; the snapshot
 * follows them and is updated synchronously on every [updateData] completion.
 */
internal class SnapshotDataStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> by delegate {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val mutableSnapshot = MutableStateFlow<Preferences?>(null)

    val snapshot: StateFlow<Preferences?> = mutableSnapshot.asStateFlow()

    init {
        scope.launch {
            val initial = runCatching { delegate.data.first() }.getOrNull() ?: return@launch
            mutableSnapshot.compareAndSet(null, initial)
        }
    }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        writeMutex.withLock {
            try {
                val updated = delegate.updateData(transform)
                mutableSnapshot.value = updated
                updated
            } catch (e: Throwable) {
                scope.launch {
                    writeMutex.withLock {
                        runCatching { delegate.data.first() }.getOrNull()?.let { mutableSnapshot.value = it }
                    }
                }
                throw e
            }
        }
}

/** The settings as last read; null before the first read after the app started, or for a store without a snapshot. */
fun DataStore<Preferences>.snapshot(): Preferences? = (this as? SnapshotDataStore)?.snapshot?.value

/** [read] applied to the settings as last read ([snapshot]); null before the first read. */
fun <T> DataStore<Preferences>.cached(read: (Preferences) -> T): T? = snapshot()?.let(read)
