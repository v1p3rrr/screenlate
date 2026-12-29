package com.vpr.screenlate.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiConnectionTestResult
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.translate.TranslationLanguages
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.settings.SettingsReset
import com.vpr.screenlate.settings.SettingsSection
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Live UI state for the explicit "Test connection" action on a profile form. */
data class ConnectionTestUiState(
    val running: Boolean = false,
    val result: AiConnectionTestResult? = null,
)

@HiltViewModel
class AiSettingsViewModel @Inject constructor(
    private val repository: AiSettingsRepository,
    private val secretStore: AiSecretStore,
    private val aiService: AiService,
    private val appSettings: AppSettingsRepository,
    private val settingsReset: SettingsReset,
    private val translationSettings: TranslationSettingsRepository,
) : ViewModel() {

    val settings: StateFlow<AiSettings?> =
        repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, repository.cachedSettings)

    val offlineMode: StateFlow<Boolean> =
        appSettings.offlineMode.stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedOfflineMode ?: false)

    val translationTargetTag: StateFlow<String?> =
        translationSettings.settings
            .map { it.language }
            .stateIn(viewModelScope, SharingStarted.Eagerly, translationSettings.cachedSettings?.language)

    private val mutableSecretCorrupted = MutableStateFlow(false)
    val secretStoreCorrupted: StateFlow<Boolean> = mutableSecretCorrupted

    private val mutableProfileKeys = MutableStateFlow<Map<String, String>>(emptyMap())
    val profileKeys: StateFlow<Map<String, String>> = mutableProfileKeys

    private val mutableConnectionTest = MutableStateFlow(ConnectionTestUiState())
    val connectionTest: StateFlow<ConnectionTestUiState> = mutableConnectionTest

    private var testJob: Job? = null

    init {
        viewModelScope.launch {
            settings
                .map { current -> current?.profiles.orEmpty().map(AiProfile::id) }
                .distinctUntilChanged()
                .collect { ids -> refreshKeysOffMain(ids) }
        }
    }

    private suspend fun refreshKeysOffMain(profileIds: List<String>) {
        val (loaded, corrupted) = withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, String>(profileIds.size)
            for (id in profileIds) {
                map[id] = secretStore.getKey(id).orEmpty()
            }
            map to secretStore.isCorrupted()
        }
        mutableProfileKeys.value = loaded
        mutableSecretCorrupted.value = corrupted
    }

    /** Resolves the translation target language name from [targetTag] for previewing `builtin_translate`. */
    fun translationTargetLanguageName(targetTag: String?, appLocale: Locale): String {
        val resolved = targetTag?.let { TranslationLanguages.of(it) }
            ?: TranslationLanguages.defaultFor(appLocale, Language.ENGLISH)
        return resolved.englishName
    }

    /**
     * Saves [profile] and updates its Keystore secret. Writes Keystore BEFORE DataStore so observers
     * of the updated profile never read an absent key, and runs under [NonCancellable] so leaving
     * the screen immediately after Save cannot drop the edit.
     */
    fun saveProfile(profile: AiProfile, apiKey: String, setActive: Boolean = false) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                val previous = repository.current().profiles.firstOrNull { it.id == profile.id }
                val trimmedKey = apiKey.trim()
                val (previousKey, corrupted) = withContext(Dispatchers.IO) {
                    val prev = secretStore.getKey(profile.id).orEmpty()
                    if (trimmedKey.isEmpty()) {
                        secretStore.removeKey(profile.id)
                    } else {
                        secretStore.setKey(profile.id, trimmedKey)
                    }
                    prev to secretStore.isCorrupted()
                }
                repository.upsertProfile(profile, setActive = setActive)

                val updatedKeys = LinkedHashMap(mutableProfileKeys.value)
                updatedKeys[profile.id] = withContext(Dispatchers.IO) { secretStore.getKey(profile.id).orEmpty() }
                mutableProfileKeys.value = updatedKeys
                mutableSecretCorrupted.value = corrupted

                val onlyNameChanged = previous != null &&
                    previousKey == trimmedKey &&
                    previous.copy(name = profile.name) == profile
                if (!onlyNameChanged) {
                    aiService.invalidateProfileCache(profile.id)
                }
            }
        }
    }

    fun setActiveProfile(profileId: String) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.setActiveProfile(profileId) }
        }
    }

    fun saveExternalApp(app: AiExternalApp, setDefault: Boolean = false) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.upsertExternalApp(app, setDefault = setDefault) }
        }
    }

    fun deleteExternalApp(appId: String) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.deleteExternalApp(appId) }
        }
    }

    fun setDefaultTarget(target: AiTargetRef) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.setDefaultTarget(target) }
        }
    }

    fun deleteProfile(profileId: String) {
        clearConnectionTest()
        viewModelScope.launch {
            withContext(NonCancellable) {
                repository.deleteProfile(profileId)
                val corrupted = withContext(Dispatchers.IO) {
                    secretStore.removeKey(profileId)
                    secretStore.isCorrupted()
                }
                aiService.invalidateProfileCache(profileId)
                val updatedKeys = LinkedHashMap(mutableProfileKeys.value)
                updatedKeys.remove(profileId)
                mutableProfileKeys.value = updatedKeys
                mutableSecretCorrupted.value = corrupted
            }
        }
    }

    fun testConnection(profile: AiProfile, apiKey: String) {
        if (testJob?.isActive == true) return
        mutableConnectionTest.value = ConnectionTestUiState(running = true, result = null)
        testJob = viewModelScope.launch {
            val result = aiService.testConnection(profile, apiKey)
            mutableConnectionTest.value = ConnectionTestUiState(running = false, result = result)
        }
    }

    fun clearConnectionTest() {
        testJob?.cancel()
        mutableConnectionTest.value = ConnectionTestUiState()
    }

    fun setAnswerLanguage(language: AiAnswerLanguage) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.setAnswerLanguage(language) }
        }
    }

    fun reorderMenuScenarios(orderedIds: List<String>) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.reorderMenuScenarios(orderedIds) }
        }
    }

    fun setScenarioEnabled(scenarioId: String, enabled: Boolean) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.setScenarioEnabled(scenarioId, enabled) }
        }
    }

    fun saveScenario(scenario: AiScenario) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.upsertScenario(scenario) }
        }
    }

    fun deleteScenario(scenarioId: String) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.deleteScenario(scenarioId) }
        }
    }

    fun resetBuiltInScenario(kind: BuiltInScenarioKind) {
        viewModelScope.launch {
            withContext(NonCancellable) { repository.resetScenario(kind) }
        }
    }

    fun resetSettings() {
        testJob?.cancel()
        mutableConnectionTest.value = ConnectionTestUiState()
        viewModelScope.launch {
            withContext(NonCancellable) {
                settingsReset.reset(SettingsSection.AI)
                val corrupted = withContext(Dispatchers.IO) { secretStore.isCorrupted() }
                mutableProfileKeys.value = emptyMap()
                mutableSecretCorrupted.value = corrupted
            }
        }
    }
}
