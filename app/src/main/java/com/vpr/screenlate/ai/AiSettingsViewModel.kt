package com.vpr.screenlate.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiConnectionTestResult
import com.vpr.screenlate.core.ai.AiProfile
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.settings.SettingsReset
import com.vpr.screenlate.settings.SettingsSection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
) : ViewModel() {

    val settings: StateFlow<AiSettings?> =
        repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, repository.cachedSettings)

    val offlineMode: StateFlow<Boolean> =
        appSettings.offlineMode.stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedOfflineMode ?: false)

    private val mutableSecretCorrupted = MutableStateFlow(secretStore.isCorrupted())
    val secretStoreCorrupted: StateFlow<Boolean> = mutableSecretCorrupted

    private val mutableConnectionTest = MutableStateFlow(ConnectionTestUiState())
    val connectionTest: StateFlow<ConnectionTestUiState> = mutableConnectionTest

    private var testJob: Job? = null

    fun getKey(profileId: String): String {
        val key = secretStore.getKey(profileId).orEmpty()
        mutableSecretCorrupted.value = secretStore.isCorrupted()
        return key
    }

    fun hasKey(profileId: String): Boolean {
        val present = secretStore.hasKey(profileId)
        mutableSecretCorrupted.value = secretStore.isCorrupted()
        return present
    }

    /**
     * Saves [profile] and updates its Keystore secret. Invalidates cached responses for this profile
     * only when credentials or request-affecting fields change (display-name edits preserve cache).
     */
    fun saveProfile(profile: AiProfile, apiKey: String, setActive: Boolean = false) {
        viewModelScope.launch {
            val previous = repository.current().profiles.firstOrNull { it.id == profile.id }
            val previousKey = secretStore.getKey(profile.id).orEmpty()
            val trimmedKey = apiKey.trim()

            repository.upsertProfile(profile, setActive = setActive)
            if (trimmedKey.isEmpty()) {
                secretStore.removeKey(profile.id)
            } else {
                secretStore.setKey(profile.id, trimmedKey)
            }
            mutableSecretCorrupted.value = secretStore.isCorrupted()

            val onlyNameChanged = previous != null &&
                previousKey == trimmedKey &&
                previous.copy(name = profile.name) == profile
            if (!onlyNameChanged) {
                aiService.invalidateProfileCache(profile.id)
            }
        }
    }

    fun setActiveProfile(profileId: String) {
        viewModelScope.launch { repository.setActiveProfile(profileId) }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            repository.deleteProfile(profileId)
            secretStore.removeKey(profileId)
            aiService.invalidateProfileCache(profileId)
            mutableSecretCorrupted.value = secretStore.isCorrupted()
        }
    }

    fun testConnection(profile: AiProfile, apiKey: String) {
        testJob?.cancel()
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
        viewModelScope.launch { repository.setAnswerLanguage(language) }
    }

    fun reorderMenuScenarios(orderedIds: List<String>) {
        viewModelScope.launch { repository.reorderMenuScenarios(orderedIds) }
    }

    fun setScenarioEnabled(scenarioId: String, enabled: Boolean) {
        viewModelScope.launch { repository.setScenarioEnabled(scenarioId, enabled) }
    }

    fun saveScenario(scenario: AiScenario) {
        viewModelScope.launch { repository.upsertScenario(scenario) }
    }

    fun deleteScenario(scenarioId: String) {
        viewModelScope.launch { repository.deleteScenario(scenarioId) }
    }

    fun resetBuiltInScenario(kind: BuiltInScenarioKind) {
        viewModelScope.launch { repository.resetScenario(kind) }
    }

    fun resetSettings() {
        testJob?.cancel()
        mutableConnectionTest.value = ConnectionTestUiState()
        viewModelScope.launch {
            withContext(NonCancellable) {
                settingsReset.reset(SettingsSection.AI)
            }
            mutableSecretCorrupted.value = secretStore.isCorrupted()
        }
    }
}
