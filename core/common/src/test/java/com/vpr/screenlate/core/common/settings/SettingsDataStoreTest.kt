package com.vpr.screenlate.core.common.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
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
}
