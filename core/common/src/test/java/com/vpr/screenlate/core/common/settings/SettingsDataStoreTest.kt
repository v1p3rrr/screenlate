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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
}
