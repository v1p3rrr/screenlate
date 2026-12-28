package com.vpr.screenlate.settings

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollections
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

class SettingsResetNaminoriTest {
    private val temp: File = Files.createTempDirectory("reset-naminori").toFile()

    @After
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `resetting Japanese ANKI clears Naminori secret, status cache, and last saved note while English reset preserves secret`() = runTest {
        val store = MemoryStore(
            mutablePreferencesOf(
                stringPreferencesKey(AnkiSettingsRepository.LAST_SAVED_NOTE_JSON_KEY) to """{"type":"naminori","cardId":"c1"}""",
                longPreferencesKey(AnkiSettingsRepository.LAST_SAVED_NOTE_LEGACY_KEY) to 42L,
                stringPreferencesKey("anki_settings") to "{}",
                stringPreferencesKey("anki_settings_en") to "{}",
            ),
        )
        val ctx = TestContext(temp)
        val appSettings = AppSettingsRepository(store)
        val aiSecrets = object : AiSecretStore {
            override fun getKey(profileId: String): String? = null
            override fun hasKey(profileId: String): Boolean = false
            override fun setKey(profileId: String, key: String) {}
            override fun removeKey(profileId: String) {}
            override fun clearAll() {}
            override fun isCorrupted(): Boolean = false
        }
        val naminoriSecrets = InMemoryNaminoriSecretStore("nmn_secret")
        val statusCache = NaminoriStatusCache().apply { markTokenInvalid() }
        var invalidated = 0
        val reset = SettingsReset(
            context = ctx,
            dataStore = store,
            eInkSizes = EInkSizes(appSettings, OverlaySettingsRepository(store), PopupAppearanceRepository(store)),
            audioSettings = AudioSettingsRepository(store, OfflineAudioCollections(ctx)),
            aiSecretStore = aiSecrets,
            aiService = AiService(AiSettingsRepository(store), aiSecrets, { false }, OkHttpClient(), { false }),
            naminoriSecretStore = naminoriSecrets,
            naminoriStatusCache = statusCache,
            invalidateAnkiNotes = { invalidated++ },
        )

        // Resetting English clears shared last-saved keys cleanly but must NOT wipe Japanese Naminori token.
        reset.reset(SettingsSection.ANKI, Language.ENGLISH)
        assertThat(naminoriSecrets.hasToken()).isTrue()
        assertThat(invalidated).isEqualTo(0)

        // Resetting Japanese clears the Naminori token, status cache, and invalidates AnkiNotes.
        reset.reset(SettingsSection.ANKI, Language.JAPANESE)
        assertThat(naminoriSecrets.hasToken()).isFalse()
        assertThat(statusCache.tokenInvalid).isFalse()
        assertThat(invalidated).isEqualTo(1)
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey(AnkiSettingsRepository.LAST_SAVED_NOTE_JSON_KEY)]).isNull()
        assertThat(prefs[longPreferencesKey(AnkiSettingsRepository.LAST_SAVED_NOTE_LEGACY_KEY)]).isNull()
    }

    private class TestContext(base: File) : ContextWrapper(null) {
        private val files = File(base, "files").apply { mkdirs() }
        private val noBackup = File(base, "nobackup").apply { mkdirs() }
        private val cache = File(base, "cache").apply { mkdirs() }
        override fun getFilesDir(): File = files
        override fun getNoBackupFilesDir(): File = noBackup
        override fun getCacheDir(): File = cache
    }

    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        private val flow = MutableStateFlow(initial)
        override val data: Flow<Preferences> = flow
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(flow.value).also { flow.value = it }
    }
}
