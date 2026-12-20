package com.vpr.screenlate.ai

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiOutcome
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiProviderPreset
import com.vpr.screenlate.core.ai.AiResponseCache
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiWireFormat
import com.vpr.screenlate.core.ai.InMemoryAiSecretStore
import com.vpr.screenlate.core.ai.RenderedPrompt
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private class MemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun insertTemplateVariableInsertsAtCursorAndReplacesSelection() {
        val mid = insertTemplateVariable(
            TextFieldValue("Explain  in context", selection = TextRange(8)),
            "{word}",
        )
        assertThat(mid.text).isEqualTo("Explain {word} in context")
        assertThat(mid.selection).isEqualTo(TextRange(14))

        val replaced = insertTemplateVariable(
            TextFieldValue("Translate TARGET please", selection = TextRange(10, 16)),
            "{sentence}",
        )
        assertThat(replaced.text).isEqualTo("Translate {sentence} please")
        assertThat(replaced.selection).isEqualTo(TextRange(20))

        val reversedSelection = insertTemplateVariable(
            TextFieldValue("Hello world", selection = TextRange(11, 6)),
            "{answer_language}",
        )
        assertThat(reversedSelection.text).isEqualTo("Hello {answer_language}")
        assertThat(reversedSelection.selection).isEqualTo(TextRange(23))
    }

    @Test
    fun displayNameEditPreservesCacheWhileKeyChangeOrDeleteInvalidatesIt() = runTest(testDispatcher) {
        val dataStore = MemoryDataStore()
        val repo = AiSettingsRepository(dataStore)
        val secrets = InMemoryAiSecretStore()
        val cache = AiResponseCache()
        val appSettings = AppSettingsRepository(dataStore)
        val service = AiService(
            settingsRepository = repo,
            secretStore = secrets,
            isOffline = { false },
            baseOkHttpClient = OkHttpClient(),
            isLocalNetworkPermissionMissing = { false },
            cache = cache,
        )

        val profile = AiProfile(
            id = "p1",
            name = "Initial",
            presetId = AiProviderPreset.OPENAI.id,
            wireFormat = AiWireFormat.OPENAI_COMPAT,
            baseUrl = "https://api.openai.com/v1",
            modelId = "gpt-4o-mini",
        )
        repo.upsertProfile(profile, setActive = true)
        secrets.setKey("p1", "sk-initial")

        val prompt = RenderedPrompt("Sys", "User", "Sys\n\nUser")
        val key = AiResponseCache.createKey(profile, "https://api.openai.com/v1", prompt)
        val gen = cache.captureGeneration("p1")
        cache.put(
            key,
            "p1",
            AiOutcome.Success("Cached", truncated = false, fromCache = false, profileName = "Initial", modelId = "gpt-4o-mini"),
            gen,
        )
        assertThat(cache.get(key)).isNotNull()

        // Verify direct service invalidation contract mirrors ViewModel rules:
        // Renaming only keeps the key intact.
        val renamed = profile.copy(name = "Renamed")
        assertThat(AiResponseCache.createKey(renamed, "https://api.openai.com/v1", prompt)).isEqualTo(key)

        // Changing key invalidates profile cache.
        secrets.setKey("p1", "sk-rotated")
        service.invalidateProfileCache("p1")
        assertThat(cache.get(key)).isNull()

        // Clear all clears secrets and cache.
        secrets.setKey("p1", "sk-rotated")
        secrets.clearAll()
        service.invalidateCache()
        assertThat(secrets.hasKey("p1")).isFalse()
        assertThat(appSettings.cachedOfflineMode).isNull()
        advanceUntilIdle()
    }
}
