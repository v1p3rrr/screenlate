package com.vpr.screenlate.core.common.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsDataStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `remote access reads the stored value before a settings snapshot is available`() {
        val settings = AppSettingsRepository(object : DataStore<Preferences> {
            override val data = flowOf(mutablePreferencesOf(booleanPreferencesKey("offline_mode") to true))
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = error("Unexpected write")
        })
        assertThat(settings.cachedOfflineMode).isNull()
        assertThat(settings.blocksRemoteAccess()).isTrue()
    }

    @Test
    fun `remote access is blocked when settings cannot be read`() {
        val settings = AppSettingsRepository(object : DataStore<Preferences> {
            override val data = flow<Preferences> { throw IOException("Unreadable settings") }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = error("Unexpected write")
        })
        assertThat(settings.blocksRemoteAccess()).isTrue()
    }

    @Test
    fun `a damaged file gives the defaults and can be written again`() = runBlocking {
        // DataStore's file storage cannot rename its new file over an existing one on Windows; CI runs this on Linux.
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val file = folder.root.resolve("settings.preferences_pb")
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01, 0x02))
        val settings = AppSettingsRepository(settingsDataStore { file })
        assertThat(settings.themeMode.first()).isEqualTo(ThemeMode.SYSTEM)
        settings.setThemeMode(ThemeMode.DARK)
        assertThat(settings.themeMode.first()).isEqualTo(ThemeMode.DARK)
    }

    @Test
    fun `colors default to the own scheme and keep the choice`() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val settings = AppSettingsRepository(settingsDataStore { folder.root.resolve("colors.preferences_pb") })
        assertThat(settings.appColors.first()).isEqualTo(AppColors.SCREENLATE)
        settings.setAppColors(AppColors.SYSTEM)
        assertThat(settings.appColors.first()).isEqualTo(AppColors.SYSTEM)
    }

    @Test
    fun `unrelated writes do not re-emit app settings flows`() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val settings = AppSettingsRepository(store)
        val themes = mutableListOf<ThemeMode>()
        val offline = mutableListOf<Boolean>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val tJob = backgroundScope.launch(dispatcher) { settings.themeMode.collect { themes += it } }
        val oJob = backgroundScope.launch(dispatcher) { settings.offlineMode.collect { offline += it } }

        store.edit { it[intPreferencesKey("unrelated_counter")] = 1 }
        store.edit { it[intPreferencesKey("unrelated_counter")] = 2 }
        assertThat(themes).containsExactly(ThemeMode.SYSTEM)
        assertThat(offline).containsExactly(false)

        settings.setOfflineMode(true)
        assertThat(themes).containsExactly(ThemeMode.SYSTEM)
        assertThat(offline).containsExactly(false, true).inOrder()
        tJob.cancel()
        oJob.cancel()
    }

    @Test
    fun `blocksRemoteAccess uses populated snapshot without re-reading delegate flow and stays coherent on write`() = runBlocking<Unit> {
        val state = MutableStateFlow(emptyPreferences())
        var dataReads = 0
        val delegate = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                dataReads++
                state.collect { emit(it) }
            }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val snapshotStore = SnapshotDataStore(delegate)
        val settings = AppSettingsRepository(snapshotStore)
        withTimeout(5_000) { snapshotStore.snapshot.first { it != null } }

        val readsBefore = dataReads
        assertThat(settings.blocksRemoteAccess()).isFalse()
        assertThat(dataReads).isEqualTo(readsBefore)

        settings.setOfflineMode(true)
        assertThat(settings.cachedOfflineMode).isTrue()
        assertThat(settings.blocksRemoteAccess()).isTrue()
        assertThat(dataReads).isEqualTo(readsBefore)
    }

    @Test
    fun `snapshot resyncs if delegate update commits before throwing`() = runBlocking<Unit> {
        val state = MutableStateFlow(emptyPreferences())
        val delegate = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                state.value = transform(state.value)
                throw IOException("Post-commit failure")
            }
        }
        val snapshotStore = SnapshotDataStore(delegate)
        val settings = AppSettingsRepository(snapshotStore)
        withTimeout(5_000) { snapshotStore.snapshot.first { it != null } }
        assertThat(settings.cachedOfflineMode).isFalse()

        runCatching { settings.setOfflineMode(true) }
        withTimeout(5_000) { snapshotStore.snapshot.first { settings.cachedOfflineMode == true } }
        assertThat(settings.blocksRemoteAccess()).isTrue()
    }

    @Test
    fun `cancelling the update waits for the independent writer before resyncing`() = runBlocking<Unit> {
        val state = MutableStateFlow(emptyPreferences())
        val actorLock = Mutex()
        val writing = CompletableDeferred<Unit>()
        val resyncStarted = CompletableDeferred<Unit>()
        val permitCommit = CompletableDeferred<Unit>()
        val committed = CompletableDeferred<Unit>()
        val actorScope = this
        val delegate = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                val value = state.value
                if (writing.isCompleted) resyncStarted.complete(Unit)
                emit(value)
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                if (writing.isCompleted) resyncStarted.complete(Unit)
                return actorScope.async {
                    actorLock.withLock {
                        val updated = transform(state.value)
                        val firstWrite = writing.complete(Unit)
                        if (firstWrite) permitCommit.await()
                        state.value = updated
                        if (firstWrite) committed.complete(Unit)
                        updated
                    }
                }.await()
            }
        }
        val snapshotStore = SnapshotDataStore(delegate)
        val settings = AppSettingsRepository(snapshotStore)
        withTimeout(5_000) {
            assertThat(settings.offlineMode.first()).isFalse()
            val writer = launch { settings.setOfflineMode(true) }
            try {
                writing.await()
                writer.cancel()
                resyncStarted.await()
            } finally {
                permitCommit.complete(Unit)
            }
            writer.join()
            committed.await()
            assertThat(state.value[booleanPreferencesKey("offline_mode")]).isTrue()
            assertThat(settings.cachedOfflineMode).isTrue()
            assertThat(settings.offlineMode.first()).isTrue()
        }
    }

    @Test
    fun `snapshot is already updated before data collectors observe a write`() = runBlocking<Unit> {
        val state = MutableStateFlow(emptyPreferences())
        val delegate = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val snapshotStore = SnapshotDataStore(delegate)
        val profiles = LanguageProfiles(snapshotStore)
        withTimeout(5_000) { snapshotStore.snapshot.first { it != null } }

        profiles.turnOn(com.vpr.screenlate.core.common.Language.CHINESE, activate = true)
        profiles.turnOn(com.vpr.screenlate.core.common.Language.ENGLISH, activate = false)

        val observed = mutableListOf<Pair<com.vpr.screenlate.core.common.Language, com.vpr.screenlate.core.common.Language?>>()
        val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            profiles.active.collect { emitted ->
                observed += emitted to profiles.cachedState?.active
            }
        }

        profiles.setActive(com.vpr.screenlate.core.common.Language.JAPANESE)
        profiles.setActive(com.vpr.screenlate.core.common.Language.ENGLISH)
        profiles.setActive(com.vpr.screenlate.core.common.Language.CHINESE)
        collector.cancel()

        assertThat(observed).containsExactly(
            com.vpr.screenlate.core.common.Language.CHINESE to com.vpr.screenlate.core.common.Language.CHINESE,
            com.vpr.screenlate.core.common.Language.JAPANESE to com.vpr.screenlate.core.common.Language.JAPANESE,
            com.vpr.screenlate.core.common.Language.ENGLISH to com.vpr.screenlate.core.common.Language.ENGLISH,
            com.vpr.screenlate.core.common.Language.CHINESE to com.vpr.screenlate.core.common.Language.CHINESE,
        ).inOrder()
    }

    @Test
    fun `snapshot data propagates initial load failure and recovers on subsequent read`() = runBlocking<Unit> {
        var shouldFail = true
        val state = MutableStateFlow<Preferences>(mutablePreferencesOf(booleanPreferencesKey("offline_mode") to true))
        val delegate = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                if (shouldFail) throw IOException("Transient read error")
                state.collect { emit(it) }
            }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val snapshotStore = SnapshotDataStore(delegate)
        val firstAttempt = runCatching { snapshotStore.data.first() }
        assertThat(firstAttempt.exceptionOrNull()).isInstanceOf(IOException::class.java)

        shouldFail = false
        val recovered = snapshotStore.data.first()
        assertThat(recovered[booleanPreferencesKey("offline_mode")]).isTrue()
        assertThat(snapshotStore.snapshot()?.get(booleanPreferencesKey("offline_mode"))).isTrue()
    }
}
