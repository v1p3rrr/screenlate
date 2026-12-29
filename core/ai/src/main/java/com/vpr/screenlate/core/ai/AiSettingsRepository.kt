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
import kotlinx.coroutines.flow.distinctUntilChanged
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
    private data class RawAiSettings(
        val profiles: String?,
        val activeProfile: String?,
        val externalApps: String?,
        val defaultTarget: String?,
        val answerLanguage: String?,
        val scenarios: String?,
        val translationDefault: Boolean?,
        val ankiAutoTranslate: Boolean?,
        val ankiTimeoutSec: Int?,
    )

    private fun readRaw(prefs: Preferences): RawAiSettings = RawAiSettings(
        profiles = prefs[PROFILES],
        activeProfile = prefs[ACTIVE_PROFILE],
        externalApps = prefs[EXTERNAL_APPS],
        defaultTarget = prefs[DEFAULT_TARGET],
        answerLanguage = prefs[ANSWER_LANGUAGE],
        scenarios = prefs[SCENARIOS],
        translationDefault = prefs[TRANSLATION_DEFAULT],
        ankiAutoTranslate = prefs[ANKI_AUTO_TRANSLATE],
        ankiTimeoutSec = prefs[ANKI_TIMEOUT_SEC],
    )

    val settings: Flow<AiSettings> = dataStore.data
        .map(::readRaw)
        .distinctUntilChanged()
        .map(::decodeRaw)
        .distinctUntilChanged()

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
            val hadExplicitNonApiDefault = readDefaultTargetRaw(prefs).let {
                it is AiTargetRef.ExternalApp || it is AiTargetRef.ShareSheet || it is AiTargetRef.CopyPrompt
            }
            if (setActive || prefs[ACTIVE_PROFILE] == null || updated.size == 1) {
                prefs[ACTIVE_PROFILE] = sanitized.id
                if (setActive || !hadExplicitNonApiDefault) {
                    prefs[DEFAULT_TARGET] = json.encodeToString(
                        AiTargetRef.serializer(),
                        AiTargetRef.ApiProfile(sanitized.id),
                    )
                }
            }
        }
    }

    suspend fun setActiveProfile(profileId: String) {
        dataStore.edit { prefs ->
            val profiles = readProfiles(prefs)
            if (profiles.any { it.id == profileId }) {
                prefs[ACTIVE_PROFILE] = profileId
                prefs[DEFAULT_TARGET] = json.encodeToString(
                    AiTargetRef.serializer(),
                    AiTargetRef.ApiProfile(profileId),
                )
            }
        }
    }

    /** Adds or updates a saved external AI app, optionally making it the global default destination. */
    suspend fun upsertExternalApp(app: AiExternalApp, setDefault: Boolean = false) {
        val sanitized = sanitizeExternalApp(app)
        if (!sanitized.isConfigured) return
        dataStore.edit { prefs ->
            val current = readExternalApps(prefs)
            val existingByPkg = current.firstOrNull { it.id == sanitized.id || it.packageName == sanitized.packageName }
            val resolved = if (existingByPkg != null) sanitized.copy(id = existingByPkg.id) else sanitized
            val updated = if (existingByPkg != null) {
                current.map { if (it.id == existingByPkg.id) resolved else it }
            } else {
                current + resolved
            }
            prefs[EXTERNAL_APPS] = json.encodeToString(updated)
            val noApiProfiles = readProfiles(prefs).isEmpty()
            val hasDefault = readDefaultTargetRaw(prefs) != AiTargetRef.Default
            if (setDefault || (noApiProfiles && !hasDefault)) {
                prefs[DEFAULT_TARGET] = json.encodeToString(
                    AiTargetRef.serializer(),
                    AiTargetRef.ExternalApp(resolved.id),
                )
            }
        }
    }

    /**
     * Removes [appId] from saved external apps, updates [DEFAULT_TARGET] if it pointed to [appId],
     * and reverts any scenario explicitly bound to [appId] back to [AiTargetRef.Default].
     */
    suspend fun deleteExternalApp(appId: String) {
        dataStore.edit { prefs ->
            val remaining = readExternalApps(prefs).filterNot { it.id == appId }
            if (remaining.isEmpty()) {
                prefs.remove(EXTERNAL_APPS)
            } else {
                prefs[EXTERNAL_APPS] = json.encodeToString(remaining)
            }
            if (readDefaultTargetRaw(prefs) == AiTargetRef.ExternalApp(appId)) {
                val fallbackTarget: AiTargetRef? = remaining.firstOrNull()?.let { AiTargetRef.ExternalApp(it.id) }
                    ?: (prefs[ACTIVE_PROFILE]?.takeIf { id -> readProfiles(prefs).any { it.id == id } }
                        ?: readProfiles(prefs).firstOrNull()?.id)?.let { AiTargetRef.ApiProfile(it) }
                if (fallbackTarget != null) {
                    prefs[DEFAULT_TARGET] = json.encodeToString(AiTargetRef.serializer(), fallbackTarget)
                } else {
                    prefs.remove(DEFAULT_TARGET)
                }
            }
            val currentScenarios = readScenarios(prefs)
            val rebound = currentScenarios.map { scenario ->
                if (scenario.target == AiTargetRef.ExternalApp(appId)) {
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

    /** Sets the global default AI execution target (API profile, external app, share sheet, or copy). */
    suspend fun setDefaultTarget(target: AiTargetRef) {
        dataStore.edit { prefs ->
            when (target) {
                AiTargetRef.Default -> prefs.remove(DEFAULT_TARGET)
                is AiTargetRef.ApiProfile -> {
                    val profiles = readProfiles(prefs)
                    if (profiles.any { it.id == target.profileId }) {
                        prefs[ACTIVE_PROFILE] = target.profileId
                        prefs[DEFAULT_TARGET] = json.encodeToString(AiTargetRef.serializer(), target)
                    }
                }
                is AiTargetRef.ExternalApp -> {
                    val apps = readExternalApps(prefs)
                    if (apps.any { it.id == target.appId }) {
                        prefs[DEFAULT_TARGET] = json.encodeToString(AiTargetRef.serializer(), target)
                    }
                }
                AiTargetRef.ShareSheet, AiTargetRef.CopyPrompt -> {
                    prefs[DEFAULT_TARGET] = json.encodeToString(AiTargetRef.serializer(), target)
                }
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
                if (readDefaultTargetRaw(prefs) == AiTargetRef.ApiProfile(profileId)) {
                    prefs.remove(DEFAULT_TARGET)
                }
            } else {
                prefs[PROFILES] = json.encodeToString(remaining)
                val currentActive = prefs[ACTIVE_PROFILE]
                val nextActive = if (currentActive == null || currentActive == profileId || remaining.none { it.id == currentActive }) {
                    remaining.first().id
                } else {
                    currentActive
                }
                prefs[ACTIVE_PROFILE] = nextActive
                if (readDefaultTargetRaw(prefs) == AiTargetRef.ApiProfile(profileId)) {
                    prefs[DEFAULT_TARGET] = json.encodeToString(
                        AiTargetRef.serializer(),
                        AiTargetRef.ApiProfile(nextActive),
                    )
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

    private fun read(prefs: Preferences): AiSettings = decodeRaw(readRaw(prefs))

    private fun decodeRaw(raw: RawAiSettings): AiSettings {
        val profiles = decodeProfiles(raw.profiles)
        val storedActive = raw.activeProfile
        val activeProfileId = storedActive?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id
        val externalApps = decodeExternalApps(raw.externalApps)
        val defaultTarget = resolveStoredDefaultTarget(decodeDefaultTargetRaw(raw.defaultTarget), profiles, activeProfileId, externalApps)
        val answerLanguage = decodeAnswerLanguage(raw.answerLanguage)
        val scenarios = decodeScenarios(raw.scenarios)
        val ankiTimeout = (raw.ankiTimeoutSec ?: AiSettings.DEFAULT_ANKI_TIMEOUT_SECONDS)
            .coerceIn(AiSettings.MIN_ANKI_TIMEOUT_SECONDS, AiSettings.MAX_ANKI_TIMEOUT_SECONDS)
        return AiSettings(
            profiles = profiles,
            activeProfileId = activeProfileId,
            externalApps = externalApps,
            defaultTarget = defaultTarget,
            answerLanguage = answerLanguage,
            scenarios = scenarios,
            translationByDefault = raw.translationDefault ?: false,
            ankiAutoTranslate = raw.ankiAutoTranslate ?: false,
            ankiTimeoutSeconds = ankiTimeout,
        )
    }

    private fun readExternalApps(prefs: Preferences): List<AiExternalApp> = decodeExternalApps(prefs[EXTERNAL_APPS])

    private fun decodeExternalApps(raw: String?): List<AiExternalApp> {
        if (raw == null) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { item ->
                (item as? JsonObject)?.let {
                    runCatching { sanitizeExternalApp(json.decodeFromJsonElement<AiExternalApp>(it)) }
                        .getOrNull()
                        ?.takeIf { app -> app.isConfigured }
                }
            }.distinctBy { it.id }
        }.getOrElse {
            Log.w(TAG, "Stored AI external apps are unreadable, ignoring", it.redacted())
            emptyList()
        }
    }

    private fun readDefaultTargetRaw(prefs: Preferences): AiTargetRef = decodeDefaultTargetRaw(prefs[DEFAULT_TARGET])

    private fun decodeDefaultTargetRaw(raw: String?): AiTargetRef {
        if (raw == null) return AiTargetRef.Default
        return runCatching { json.decodeFromString(AiTargetRef.serializer(), raw) }
            .getOrElse {
                Log.w(TAG, "Stored AI default target is unreadable, using default", it.redacted())
                AiTargetRef.Default
            }
    }

    private fun resolveStoredDefaultTarget(
        stored: AiTargetRef,
        profiles: List<AiProfile>,
        activeProfileId: String?,
        externalApps: List<AiExternalApp>,
    ): AiTargetRef = when (stored) {
        is AiTargetRef.ApiProfile -> if (profiles.any { it.id == stored.profileId }) stored
            else activeProfileId?.let { AiTargetRef.ApiProfile(it) } ?: AiTargetRef.Default
        is AiTargetRef.ExternalApp -> if (externalApps.any { it.id == stored.appId }) stored
            else activeProfileId?.let { AiTargetRef.ApiProfile(it) } ?: AiTargetRef.Default
        AiTargetRef.ShareSheet, AiTargetRef.CopyPrompt -> stored
        AiTargetRef.Default -> activeProfileId?.let { AiTargetRef.ApiProfile(it) } ?: AiTargetRef.Default
    }

    private fun sanitizeExternalApp(app: AiExternalApp): AiExternalApp = app.copy(
        id = app.id.trim(),
        packageName = app.packageName.trim(),
        label = app.label.trim().ifEmpty { app.packageName.trim() },
    )

    private fun readProfiles(prefs: Preferences): List<AiProfile> = decodeProfiles(prefs[PROFILES])

    private fun decodeProfiles(raw: String?): List<AiProfile> {
        if (raw == null) return emptyList()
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

    private fun decodeAnswerLanguage(raw: String?): AiAnswerLanguage {
        if (raw == null) return AiAnswerLanguage.Interface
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

    private fun readScenarios(prefs: Preferences): List<AiScenario> = decodeScenarios(prefs[SCENARIOS])

    private fun decodeScenarios(raw: String?): List<AiScenario> {
        if (raw == null) return AiBuiltInPrompts.defaultScenarios()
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
        val EXTERNAL_APPS = stringPreferencesKey("${KEY_PREFIX}external_apps")
        val DEFAULT_TARGET = stringPreferencesKey("${KEY_PREFIX}default_target")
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
            prefs.remove(EXTERNAL_APPS)
            prefs.remove(DEFAULT_TARGET)
            prefs.remove(ANSWER_LANGUAGE)
            prefs.remove(SCENARIOS)
            prefs.remove(TRANSLATION_DEFAULT)
            prefs.remove(ANKI_AUTO_TRANSLATE)
            prefs.remove(ANKI_TIMEOUT_SEC)
        }
    }
}
