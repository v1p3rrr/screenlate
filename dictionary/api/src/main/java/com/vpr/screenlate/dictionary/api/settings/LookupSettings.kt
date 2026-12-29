package com.vpr.screenlate.dictionary.api.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.common.settings.preferenceKey
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * User-defined text replacement rule applied as a lookup variant before querying dictionaries.
 *
 * @property pattern literal text or regular expression to find.
 * @property replacement replacement string (supports `$1`, `$&`, `$$` when [regex] is true).
 * @property regex whether [pattern] is a regular expression; otherwise a literal match.
 * @property ignoreCase whether matching ignores letter case.
 * @property enabled whether the rule is active.
 */
@Serializable
data class TextReplacement(
    val pattern: String,
    val replacement: String = "",
    val regex: Boolean = false,
    val ignoreCase: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Lookup settings of one language: [scanLength], [singleKanji], [mergeVariants], [textReplacements], [script] and
 * [fixedScript] are the language's own, the others are shared. [script] and [fixedScript] are set on the Languages screen.
 *
 * @property scanLength characters from the aim point that a lookup considers; the language's own default
 *   (`LanguageSupport.defaultScanLength`) until it is set.
 * @property maxResults entries shown for a lookup; 0 means no limit.
 * @property romaji Latin text is also looked up as romaji converted to kana.
 * @property singleKanji the kanji of the matched word get their own entries below the results.
 * @property mergeVariants combine results sharing the same reading and primary-dictionary definitions.
 * @property textReplacements ordered user-defined text replacements applied as lookup variants.
 * @property script for a language written in several scripts (`LanguageSupport.scriptTags`), the one for words
 *   written alike in each and for typed searches; null for a language with one.
 * @property fixedScript every word is shown in [script], whatever the text's script, where a dictionary has it so.
 */
data class LookupSettings(
    val scanLength: Int = DEFAULT_SCAN_LENGTH,
    val maxResults: Int = DEFAULT_MAX_RESULTS,
    val romaji: Boolean = false,
    val singleKanji: Boolean = true,
    val mergeVariants: Boolean = false,
    val textReplacements: List<TextReplacement> = emptyList(),
    val script: String? = null,
    val fixedScript: Boolean = false,
) {
    companion object {
        /** Yomitan's defaults. */
        const val DEFAULT_SCAN_LENGTH = 16
        const val DEFAULT_MAX_RESULTS = 32
        const val MIN_SCAN_LENGTH = 1
        const val MAX_SCAN_LENGTH = 100
    }
}

@Singleton
class LookupSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private data class LanguageKeys(
        val scanLength: Preferences.Key<Int>,
        val singleKanji: Preferences.Key<Boolean>,
        val mergeVariants: Preferences.Key<Boolean>,
        val textReplacements: Preferences.Key<String>,
        val script: Preferences.Key<String>,
        val fixedScript: Preferences.Key<Boolean>,
    )

    private data class RawLookupSettings(
        val scanLength: Int?,
        val maxResults: Int?,
        val romaji: Boolean?,
        val singleKanji: Boolean?,
        val mergeVariants: Boolean?,
        val textReplacements: String?,
        val script: String?,
        val fixedScript: Boolean?,
    )

    private fun readRaw(prefs: Preferences, keys: LanguageKeys) = RawLookupSettings(
        scanLength = prefs[keys.scanLength],
        maxResults = prefs[MAX_RESULTS],
        romaji = prefs[ROMAJI],
        singleKanji = prefs[keys.singleKanji],
        mergeVariants = prefs[keys.mergeVariants],
        textReplacements = prefs[keys.textReplacements],
        script = prefs[keys.script],
        fixedScript = prefs[keys.fixedScript],
    )

    // Restored backups write the values without the setters' checks.
    private fun decodeRaw(raw: RawLookupSettings, language: Language): LookupSettings =
        LookupSettings(
            scanLength = (raw.scanLength ?: language.support.defaultScanLength)
                .coerceIn(LookupSettings.MIN_SCAN_LENGTH, LookupSettings.MAX_SCAN_LENGTH),
            maxResults = (raw.maxResults ?: LookupSettings.DEFAULT_MAX_RESULTS).coerceAtLeast(0),
            romaji = raw.romaji ?: false,
            singleKanji = raw.singleKanji ?: true,
            mergeVariants = raw.mergeVariants ?: false,
            textReplacements = raw.textReplacements?.let(::decodeReplacements).orEmpty(),
            script = language.support.scriptTags.takeIf { it.isNotEmpty() }?.let { tags ->
                raw.script?.takeIf { it in tags } ?: language.support.defaultScriptTag(Locale.getDefault())
            },
            fixedScript = raw.fixedScript ?: false,
        )

    private fun read(prefs: Preferences, language: Language): LookupSettings =
        decodeRaw(readRaw(prefs, keysFor(language)), language)

    fun settings(language: Language): Flow<LookupSettings> {
        val keys = keysFor(language)
        return dataStore.data
            .map { readRaw(it, keys) }
            .distinctUntilChanged()
            .map { decodeRaw(it, language) }
            .distinctUntilChanged()
    }

    /** The settings as last read, for a screen's first frame; null before the first read. */
    fun cachedSettings(language: Language): LookupSettings? = dataStore.cached { read(it, language) }

    suspend fun current(language: Language): LookupSettings = settings(language).first()

    suspend fun setScanLength(language: Language, value: Int) {
        dataStore.edit {
            it[keysFor(language).scanLength] = value.coerceIn(LookupSettings.MIN_SCAN_LENGTH, LookupSettings.MAX_SCAN_LENGTH)
        }
    }

    suspend fun setMaxResults(value: Int) {
        dataStore.edit { it[MAX_RESULTS] = value.coerceAtLeast(0) }
    }

    suspend fun setRomaji(enabled: Boolean) {
        dataStore.edit { it[ROMAJI] = enabled }
    }

    suspend fun setSingleKanji(language: Language, enabled: Boolean) {
        dataStore.edit { it[keysFor(language).singleKanji] = enabled }
    }

    suspend fun setMergeVariants(language: Language, enabled: Boolean) {
        dataStore.edit { it[keysFor(language).mergeVariants] = enabled }
    }

    suspend fun setTextReplacements(language: Language, rules: List<TextReplacement>) {
        val key = keysFor(language).textReplacements
        dataStore.edit {
            if (rules.isEmpty()) it.remove(key) else it[key] = json.encodeToString(replacementsSerializer, rules)
        }
    }

    /** [tag] is one of the language's `LanguageSupport.scriptTags`. */
    suspend fun setScript(language: Language, tag: String) {
        require(tag in language.support.scriptTags)
        dataStore.edit { it[keysFor(language).script] = tag }
    }

    suspend fun setFixedScript(language: Language, enabled: Boolean) {
        dataStore.edit { it[keysFor(language).fixedScript] = enabled }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        val replacementsSerializer = ListSerializer(TextReplacement.serializer())

        fun decodeReplacements(raw: String): List<TextReplacement> =
            runCatching { json.decodeFromString(replacementsSerializer, raw) }.getOrDefault(emptyList())

        val MAX_RESULTS = intPreferencesKey("lookup_max_results")
        val ROMAJI = booleanPreferencesKey("lookup_romaji")

        val LANGUAGE_KEYS = ConcurrentHashMap<Language, LanguageKeys>()

        fun keysFor(language: Language): LanguageKeys = LANGUAGE_KEYS.computeIfAbsent(language) {
            LanguageKeys(
                scanLength = intPreferencesKey(it.preferenceKey("lookup_scan_length")),
                singleKanji = booleanPreferencesKey(it.preferenceKey("lookup_single_kanji")),
                mergeVariants = booleanPreferencesKey(it.preferenceKey("lookup_merge_variants")),
                textReplacements = stringPreferencesKey(it.preferenceKey("lookup_text_replacements")),
                script = stringPreferencesKey(it.preferenceKey("language_script")),
                fixedScript = booleanPreferencesKey(it.preferenceKey("language_fixed_script")),
            )
        }
    }
}
