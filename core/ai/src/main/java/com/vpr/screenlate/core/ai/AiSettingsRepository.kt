package com.vpr.screenlate.core.ai

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.cached
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

/**
 * Persists non-secret AI settings in the shared DataStore under the `ai_` key prefix.
 * API keys are never stored here; they live exclusively in [AiSecretStore].
 */
@Singleton
class AiSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val settings: Flow<AiSettings> = dataStore.data.map(::read)

    /** Last read [AiSettings] snapshot, or null before the first read. */
    val cachedSettings: AiSettings? get() = dataStore.cached(::read)

    suspend fun current(): AiSettings = settings.first()

    suspend fun upsertProfile(profile: AiProfile, setActive: Boolean = false) {
        val sanitized = sanitizeProfile(profile)
        dataStore.edit { prefs ->
            val current = readProfiles(prefs)
            val updated = if (current.any { it.id == sanitized.id }) {
                current.map { if (it.id == sanitized.id) sanitized else it }
            } else {
                current + sanitized
            }
            prefs[PROFILES] = json.encodeToString(updated)
            if (setActive || prefs[ACTIVE_PROFILE] == null || updated.size == 1) {
                prefs[ACTIVE_PROFILE] = sanitized.id
            }
        }
    }

    suspend fun setActiveProfile(profileId: String) {
        dataStore.edit { prefs ->
            val profiles = readProfiles(prefs)
            if (profiles.any { it.id == profileId }) {
                prefs[ACTIVE_PROFILE] = profileId
            }
        }
    }

    /**
     * Removes [profileId], selects a remaining profile as active if needed, and reverts any scenario
     * explicitly bound to [profileId] back to [AiTargetRef.Default].
     */
    suspend fun deleteProfile(profileId: String) {
        dataStore.edit { prefs ->
            val remaining = readProfiles(prefs).filterNot { it.id == profileId }
            if (remaining.isEmpty()) {
                prefs.remove(PROFILES)
                prefs.remove(ACTIVE_PROFILE)
            } else {
                prefs[PROFILES] = json.encodeToString(remaining)
                val currentActive = prefs[ACTIVE_PROFILE]
                if (currentActive == profileId || remaining.none { it.id == currentActive }) {
                    prefs[ACTIVE_PROFILE] = remaining.first().id
                }
            }
            val currentScenarios = readScenarios(prefs)
            val rebound = currentScenarios.map { scenario ->
                if (scenario.target == AiTargetRef.ApiProfile(profileId)) {
                    scenario.copy(target = AiTargetRef.Default)
                } else {
                    scenario
                }
            }
            if (rebound != currentScenarios) {
                prefs[SCENARIOS] = json.encodeToString(rebound)
            }
        }
    }

    suspend fun setAnswerLanguage(language: AiAnswerLanguage) {
        val sanitized = when (language) {
            AiAnswerLanguage.Interface -> AiAnswerLanguage.Interface
            is AiAnswerLanguage.Tag -> language.bcp47.trim().takeIf { it.isNotEmpty() }
                ?.let { AiAnswerLanguage.Tag(it) } ?: AiAnswerLanguage.Interface
            is AiAnswerLanguage.Custom -> language.name.trim().takeIf { it.isNotEmpty() }
                ?.let { AiAnswerLanguage.Custom(it) } ?: AiAnswerLanguage.Interface
        }
        dataStore.edit { prefs ->
            prefs[ANSWER_LANGUAGE] = json.encodeToString(AiAnswerLanguage.serializer(), sanitized)
        }
    }

    suspend fun upsertScenario(scenario: AiScenario) {
        dataStore.edit { prefs ->
            val current = readScenarios(prefs)
            val updated = if (current.any { it.id == scenario.id }) {
                current.map { existing ->
                    if (existing.id == scenario.id) {
                        if (existing.builtInKind != null) {
                            scenario.copy(
                                id = existing.id,
                                builtInKind = existing.builtInKind,
                                customTitle = "",
                            )
                        } else {
                            scenario.copy(builtInKind = null)
                        }
                    } else {
                        existing
                    }
                }
            } else {
                current + scenario.copy(builtInKind = null)
            }
            prefs[SCENARIOS] = json.encodeToString(updated)
        }
    }

    /** Deletes a custom scenario. Built-in scenarios cannot be deleted. */
    suspend fun deleteScenario(scenarioId: String) {
        dataStore.edit { prefs ->
            val current = readScenarios(prefs)
            val target = current.firstOrNull { it.id == scenarioId } ?: return@edit
            if (target.isBuiltIn) return@edit
            prefs[SCENARIOS] = json.encodeToString(current.filterNot { it.id == scenarioId })
        }
    }

    /** Restores a built-in scenario's system and user prompt templates to their default English text. */
    suspend fun resetScenario(kind: BuiltInScenarioKind) {
        val default = AiBuiltInPrompts.defaultScenario(kind)
        dataStore.edit { prefs ->
            val current = readScenarios(prefs)
            val updated = current.map { scenario ->
                if (scenario.builtInKind == kind) {
                    scenario.copy(
                        systemPrompt = default.systemPrompt,
                        userPrompt = default.userPrompt,
                    )
                } else {
                    scenario
                }
            }
            prefs[SCENARIOS] = json.encodeToString(updated)
        }
    }

    suspend fun setScenarioEnabled(scenarioId: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = readScenarios(prefs)
            val updated = current.map { scenario ->
                if (scenario.id == scenarioId && scenario.isPopupMenuScenario) {
                    scenario.copy(enabled = enabled)
                } else {
                    scenario
                }
            }
            prefs[SCENARIOS] = json.encodeToString(updated)
        }
    }

    /**
     * Reorders popup menu scenarios according to [orderedIds] while keeping the built-in sentence
     * translation scenario untouched and preserving any menu scenario not listed in [orderedIds].
     */
    suspend fun reorderMenuScenarios(orderedIds: List<String>) {
        dataStore.edit { prefs ->
            val current = readScenarios(prefs)
            val translate = current.filterNot { it.isPopupMenuScenario }
            val menuById = current.filter { it.isPopupMenuScenario }.associateBy { it.id }
            val ordered = orderedIds.distinct().mapNotNull { menuById[it] }
            val orderedIdSet = ordered.map { it.id }.toSet()
            val remainder = current.filter { it.isPopupMenuScenario && it.id !in orderedIdSet }
            prefs[SCENARIOS] = json.encodeToString(translate + ordered + remainder)
        }
    }

    suspend fun setTranslationByDefault(enabled: Boolean) {
        dataStore.edit { it[TRANSLATION_DEFAULT] = enabled }
    }

    suspend fun setAnkiAutoTranslate(enabled: Boolean) {
        dataStore.edit { it[ANKI_AUTO_TRANSLATE] = enabled }
    }

    suspend fun setAnkiTimeoutSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AiSettings.MIN_ANKI_TIMEOUT_SECONDS,
            AiSettings.MAX_ANKI_TIMEOUT_SECONDS,
        )
        dataStore.edit { it[ANKI_TIMEOUT_SEC] = clamped }
    }

    private fun read(prefs: Preferences): AiSettings {
        val profiles = readProfiles(prefs)
        val storedActive = prefs[ACTIVE_PROFILE]
        val activeProfileId = storedActive?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id
        val answerLanguage = readAnswerLanguage(prefs)
        val scenarios = readScenarios(prefs)
        val ankiTimeout = (prefs[ANKI_TIMEOUT_SEC] ?: AiSettings.DEFAULT_ANKI_TIMEOUT_SECONDS)
            .coerceIn(AiSettings.MIN_ANKI_TIMEOUT_SECONDS, AiSettings.MAX_ANKI_TIMEOUT_SECONDS)
        return AiSettings(
            profiles = profiles,
            activeProfileId = activeProfileId,
            answerLanguage = answerLanguage,
            scenarios = scenarios,
            translationByDefault = prefs[TRANSLATION_DEFAULT] ?: false,
            ankiAutoTranslate = prefs[ANKI_AUTO_TRANSLATE] ?: false,
            ankiTimeoutSeconds = ankiTimeout,
        )
    }

    private fun readProfiles(prefs: Preferences): List<AiProfile> {
        val raw = prefs[PROFILES] ?: return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { item ->
                (item as? JsonObject)?.let {
                    runCatching { sanitizeProfile(json.decodeFromJsonElement<AiProfile>(it)) }.getOrNull()
                }
            }.distinctBy { it.id }
        }.getOrElse {
            Log.w(TAG, "Stored AI profiles are unreadable, ignoring", it.redacted())
            emptyList()
        }
    }

    private fun readAnswerLanguage(prefs: Preferences): AiAnswerLanguage {
        val raw = prefs[ANSWER_LANGUAGE] ?: return AiAnswerLanguage.Interface
        return runCatching {
            when (val parsed = json.decodeFromString(AiAnswerLanguage.serializer(), raw)) {
                AiAnswerLanguage.Interface -> AiAnswerLanguage.Interface
                is AiAnswerLanguage.Tag -> parsed.bcp47.trim().takeIf { it.isNotEmpty() }
                    ?.let { AiAnswerLanguage.Tag(it) } ?: AiAnswerLanguage.Interface
                is AiAnswerLanguage.Custom -> parsed.name.trim().takeIf { it.isNotEmpty() }
                    ?.let { AiAnswerLanguage.Custom(it) } ?: AiAnswerLanguage.Interface
            }
        }.getOrElse {
            Log.w(TAG, "Stored AI answer language is unreadable, using interface language", it.redacted())
            AiAnswerLanguage.Interface
        }
    }

    private fun readScenarios(prefs: Preferences): List<AiScenario> {
        val raw = prefs[SCENARIOS] ?: return AiBuiltInPrompts.defaultScenarios()
        val stored = runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { item ->
                (item as? JsonObject)?.let {
                    runCatching { json.decodeFromJsonElement<AiScenario>(it) }.getOrNull()
                }
            }
        }.getOrElse {
            Log.w(TAG, "Stored AI scenarios are unreadable, using defaults", it.redacted())
            return AiBuiltInPrompts.defaultScenarios()
        }
        val deduplicated = stored.distinctBy { it.id }
        val existingBuiltIns = deduplicated.mapNotNull { it.builtInKind }.toSet()
        val missingBuiltIns = BuiltInScenarioKind.entries
            .filter { it !in existingBuiltIns }
            .map { AiBuiltInPrompts.defaultScenario(it) }
        val all = deduplicated + missingBuiltIns
        // Keep the built-in translation scenario enabled and at the head of the list.
        val translate = all.firstOrNull { it.builtInKind == BuiltInScenarioKind.TRANSLATE }
            ?.copy(enabled = true)
            ?: AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE)
        val others = all.filterNot { it.builtInKind == BuiltInScenarioKind.TRANSLATE }
        return listOf(translate) + others
    }

    private fun sanitizeProfile(profile: AiProfile): AiProfile = profile.copy(
        id = profile.id.trim(),
        name = profile.name.trim(),
        baseUrl = profile.baseUrl.trim(),
        modelId = profile.modelId.trim(),
        timeoutSeconds = profile.timeoutSeconds.coerceIn(
            AiProfile.MIN_TIMEOUT_SECONDS,
            AiProfile.MAX_TIMEOUT_SECONDS,
        ),
        maxTokens = profile.maxTokens?.coerceIn(
            AiProfile.MIN_MAX_TOKENS,
            AiProfile.MAX_MAX_TOKENS,
        ),
        temperature = profile.temperature?.takeIf { !it.isNaN() && !it.isInfinite() }
            ?.coerceIn(AiProfile.MIN_TEMPERATURE, AiProfile.MAX_TEMPERATURE),
    )

    companion object {
        /** Shared prefix for all non-secret AI settings keys, used by SettingsReset and BackupArchive. */
        const val KEY_PREFIX = "ai_"

        private const val TAG = "AiSettings"

        val PROFILES = stringPreferencesKey("${KEY_PREFIX}profiles")
        val ACTIVE_PROFILE = stringPreferencesKey("${KEY_PREFIX}active_profile")
        val ANSWER_LANGUAGE = stringPreferencesKey("${KEY_PREFIX}answer_language")
        val SCENARIOS = stringPreferencesKey("${KEY_PREFIX}scenarios")
        val TRANSLATION_DEFAULT = booleanPreferencesKey("${KEY_PREFIX}translation_default")
        val ANKI_AUTO_TRANSLATE = booleanPreferencesKey("${KEY_PREFIX}anki_auto_translate")
        val ANKI_TIMEOUT_SEC = intPreferencesKey("${KEY_PREFIX}anki_timeout_sec")

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** Removes every `ai_*` key from [prefs]. Secrets are cleared separately via [AiSecretStore.clearAll]. */
        fun clearPreferences(prefs: MutablePreferences) {
            prefs.remove(PROFILES)
            prefs.remove(ACTIVE_PROFILE)
            prefs.remove(ANSWER_LANGUAGE)
            prefs.remove(SCENARIOS)
            prefs.remove(TRANSLATION_DEFAULT)
            prefs.remove(ANKI_AUTO_TRANSLATE)
            prefs.remove(ANKI_TIMEOUT_SEC)
        }
    }
}
