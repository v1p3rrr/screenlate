package com.vpr.screenlate.backup

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.audio.SharedAudioSettings
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.ocr.model.OcrModelChoices
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.dictionary.api.imports.DownloadRouteKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryEntity
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.dictionaryKey
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.settings.SHOW_SOURCE_TEXT_KEY
import com.vpr.screenlate.settings.SettingsKeys
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Parts of a backup that are restored separately; each replaces what the app has. */
enum class BackupSection {
    /** Theme, e-ink mode, update announcements. */
    GENERAL,
    BUBBLE,
    LOOKUP,

    /** Popup font, text size and custom CSS. Backups of older versions have the installed fonts here too. */
    POPUP,

    /** The installed fonts; a backup of an older version has them with [POPUP]. */
    FONTS,
    ANKI,
    AUDIO,

    /** The translation button, notes, services, language and favorites. */
    TRANSLATION,

    /** AI profiles (without API keys), answer language, and prompt scenarios. */
    AI,

    /** Order, switches and languages of the dictionaries, and the one used for sorting. */
    DICTIONARY_LIST,

    /** The dictionaries themselves, in the app's own converted format. */
    DICTIONARY_FILES,
}

/**
 * Archive layout: [MANIFEST] first, then [SETTINGS], [DICTIONARIES], the font files under [FONTS], the files of each
 * recognition model under `models/<id>/` and the files of each dictionary under `dictionary-files/<index in the list>/`.
 * Versions before the models skip their entries.
 */
object BackupLayout {
    const val LEGACY_FORMAT = 1
    const val FORMAT = 2
    const val MANIFEST = "screenlate-backup.json"
    const val SETTINGS = "settings.json"
    const val DICTIONARIES = "dictionaries.json"
    const val FONTS = "fonts/"
    const val MODELS = "models/"
    const val DICTIONARY_FILES = "dictionary-files/"

    /** The list index and the path inside the dictionary directory, or null for other entries. */
    fun dictionaryFile(entry: String): Pair<Int, String>? {
        if (!entry.startsWith(DICTIONARY_FILES)) return null
        val rest = entry.removePrefix(DICTIONARY_FILES)
        val index = rest.substringBefore('/').toIntOrNull() ?: return null
        val path = rest.substringAfter('/', "")
        return if (safePath(path)) index to path else null
    }

    /** The model id and the path inside the model's directory, or null for other entries. */
    fun modelFile(entry: String): Pair<String, String>? {
        if (!entry.startsWith(MODELS)) return null
        val rest = entry.removePrefix(MODELS)
        val id = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        return if (safePath(id) && safePath(path)) id to path else null
    }

    /** The font file name, or null for other entries. */
    fun fontFile(entry: String): String? =
        entry.takeIf { it.startsWith(FONTS) }?.removePrefix(FONTS)?.takeIf { safePath(it) && '/' !in it }

    /** A relative path that stays inside its directory. */
    fun safePath(path: String): Boolean =
        path.isNotEmpty() && !path.startsWith('/') && '\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

/**
 * @property format format version: 1 for general backups, 2 when [sectionLanguages] narrows any section.
 * @property sections what the backup holds; [BackupSection.DICTIONARY_FILES] only when the dictionaries were included.
 * @property languages codes of the languages whose own settings and files it holds, in the order they were turned on;
 *   null in a backup of an older version (see [BackupLanguages.of]).
 * @property models the recognition models in the archive.
 * @property sectionLanguages per-section language codes where a section narrows [languages].
 */
@Serializable
data class BackupManifest(
    val format: Int = BackupLayout.LEGACY_FORMAT,
    val appVersion: String,
    val createdAt: Long,
    val sections: List<BackupSection>,
    val languages: List<String>? = null,
    val models: List<BackupModel> = emptyList(),
    val sectionLanguages: Map<String, List<String>> = emptyMap(),
) {
    /** Some version 1 writers allowed settings for languages omitted from the archive's general list. */
    fun legacySectionOnlyLanguages(section: BackupSection): Set<String> {
        if (format != BackupLayout.LEGACY_FORMAT || languages == null) return emptySet()
        return sectionLanguages[section.name].orEmpty().toSet() - languages.toSet()
    }
}

/**
 * A recognition model in a backup, with its files under `models/<id>/`.
 *
 * @property languages codes of the backup's languages that use it.
 */
@Serializable
data class BackupModel(val id: String, val version: String, val engine: String, val languages: List<String>, val bytes: Long = 0)

/** Settings kept in the shared preferences file, grouped by the section each key belongs to. */
object BackupPreferences {
    private const val E_INK = "e_ink"
    private val general = setOf(
        "theme_mode",
        "theme_colors",
        "theme_color_mode",
        "theme_color_preset",
        "theme_color_custom",
        E_INK,
        "download_source",
        "update_announce",
        LanguageProfiles.TURNED_ON.name,
        LanguageProfiles.ACTIVE.name,
        LanguageProfiles.STARRED.name,
        LanguageProfiles.FLAGS.name,
    )

    /** Japanese's audio settings, which also hold the values every language shares ([SharedAudioSettings]). */
    private const val AUDIO = "audio_settings"

    /** The turned-on languages, which [restore] adds to rather than replaces. */
    private val profile = setOf(
        LanguageProfiles.TURNED_ON.name,
        LanguageProfiles.ACTIVE.name,
        LanguageProfiles.STARRED.name,
        LanguageProfiles.FLAGS.name,
    )

    /**
     * The section of a preference key; null for state the app keeps for itself (one-time hints, update checks,
     * migrations), which a backup leaves out. The sort dictionaries are kept by title with the dictionary list. Each
     * language's settings go with their page's section, those of the Languages screen with the turned-on languages.
     */
    fun sectionOf(key: String): BackupSection? = when {
        key in general || SettingsKeys.onLanguagesScreen(key) -> BackupSection.GENERAL
        key == SHOW_SOURCE_TEXT_KEY -> BackupSection.POPUP
        key.startsWith("overlay_") || key.startsWith(OcrModelChoices.KEY) -> BackupSection.BUBBLE
        key.startsWith("lookup_") -> BackupSection.LOOKUP
        key == OverlaySettingsRepository.VIDEO_AUTO_RESUME_TOUCHED_KEY -> null
        key.startsWith("popup_") -> BackupSection.POPUP
        key == CropAreaRepository.REMEMBER_AREA_KEY || (key.startsWith("anki_settings") && SettingsKeys.languageOf(key) != null) -> BackupSection.ANKI
        key == RecordingSettingsRepository.RECORDING_ENABLED_KEY -> null
        key.startsWith("audio_") || key.startsWith("sentence_") -> BackupSection.AUDIO
        key.startsWith(TranslationSettingsRepository.KEY_PREFIX) -> BackupSection.TRANSLATION
        key.startsWith(AiSettingsRepository.KEY_PREFIX) -> BackupSection.AI
        else -> null
    }

    /** Whether [key] belongs to one of [sections] and is shared or one of its section's languages' own. */
    fun includes(
        key: String,
        sections: Set<BackupSection>,
        languages: Set<Language>,
        sectionLanguages: Map<BackupSection, Set<Language>> = emptyMap(),
    ): Boolean {
        val section = sectionOf(key) ?: return false
        if (section !in sections) return false
        val selected = sectionLanguages[section] ?: languages
        return SettingsKeys.languageOf(key).let { it == null || (it in languages && it in selected) }
    }

    /**
     * The backed-up preferences of [sections] and [languages] (narrowed per section by [sectionLanguages]) as
     * `{"key": {"type": "int", "value": 3}}`. Without Japanese in the audio languages, its audio settings keep only
     * the values every language shares.
     */
    fun encode(
        preferences: Preferences,
        sections: Set<BackupSection> = BackupSection.entries.toSet(),
        languages: Set<Language> = Language.entries.toSet(),
        sectionLanguages: Map<BackupSection, Set<Language>> = emptyMap(),
    ): JsonObject = buildJsonObject {
        val includesJapaneseAudio = includes(AUDIO, sections, languages, sectionLanguages)
        for ((key, stored) in preferences.asMap().entries.sortedBy { it.key.name }) {
            val sharedAudio = key.name == AUDIO && BackupSection.AUDIO in sections && !includesJapaneseAudio
            if (!sharedAudio && !includes(key.name, sections, languages, sectionLanguages)) continue
            val value = if (sharedAudio && stored is String) SharedAudioSettings.only(stored) else stored
            val (type, json) = when (value) {
                is Boolean -> "boolean" to JsonPrimitive(value)
                is Int -> "int" to JsonPrimitive(value)
                is Long -> "long" to JsonPrimitive(value)
                is Float -> "float" to JsonPrimitive(value)
                is Double -> "double" to JsonPrimitive(value)
                is String -> "string" to JsonPrimitive(value)
                is Set<*> -> "stringSet" to JsonArray(value.map { JsonPrimitive(it as String) })
                else -> continue
            }
            put(key.name, JsonObject(mapOf(TYPE to JsonPrimitive(type), VALUE to json)))
        }
    }

    /** Typed values read back; unknown types and keys outside the backed-up sections are skipped. */
    fun decode(json: JsonObject): Map<Preferences.Key<*>, Any> = buildMap {
        for ((name, element) in json) {
            if (sectionOf(name) == null) continue
            runCatching { typed(name, element.jsonObject) }.getOrNull()?.let { (key, value) -> put(key, value) }
        }
    }

    private fun typed(name: String, entry: JsonObject): Pair<Preferences.Key<*>, Any>? {
        val value: JsonElement = entry[VALUE] ?: return null
        return when (entry[TYPE]?.jsonPrimitive?.content) {
            "boolean" -> Pair(booleanPreferencesKey(name), value.jsonPrimitive.boolean)
            "int" -> Pair(intPreferencesKey(name), value.jsonPrimitive.int)
            "long" -> Pair(longPreferencesKey(name), value.jsonPrimitive.long)
            "float" -> Pair(floatPreferencesKey(name), value.jsonPrimitive.float)
            "double" -> Pair(doublePreferencesKey(name), value.jsonPrimitive.double)
            "string" -> Pair(stringPreferencesKey(name), value.jsonPrimitive.content)
            "stringSet" -> Pair(stringSetPreferencesKey(name), value.jsonArray.map { it.jsonPrimitive.content }.toSet())
            else -> null
        }
    }

    /** Whether the decoded [backup] has e-ink mode on; a restored General section without the key turns it off. */
    fun eInk(backup: Map<Preferences.Key<*>, Any>): Boolean =
        backup.entries.firstOrNull { it.key.name == E_INK }?.value as? Boolean ?: false

    /**
     * Replaces the keys of [sections] that are shared or [languages]' own: the app's own values go, the backup's come
     * in; other languages keep theirs. Without Japanese, only the shared values of its audio settings come in. The
     * General section turns [languages] on and takes the backup's active language, stars and flags for them
     * ([BackupLanguages.merged]); no language is turned off. A backup of an older version without the translation
     * button keeps it on, as that version had it.
     */
    @Suppress("UNCHECKED_CAST")
    fun restore(
        preferences: MutablePreferences,
        backup: Map<Preferences.Key<*>, Any>,
        sections: Set<BackupSection>,
        languages: Set<Language> = Language.entries.toSet(),
        sectionLanguages: Map<BackupSection, Set<Language>> = emptyMap(),
        legacySectionOnlyLanguages: Map<BackupSection, Set<Language>> = emptyMap(),
    ) {
        val current = if (preferences[LanguageProfiles.FIRST_RUN] == true) null else LanguageProfiles.read(preferences)
        val expandedScopes = legacySectionOnlyLanguages.mapValues { (_, extra) -> languages + extra }
        fun allows(key: String): Boolean =
            includes(key, sections, expandedScopes[sectionOf(key)] ?: languages, sectionLanguages)
        fun restores(key: String) = key !in profile && allows(key)
        preferences.asMap().keys.filter { restores(it.name) }.toList().forEach { preferences.remove(it) }
        for ((key, value) in backup) {
            if (restores(key.name)) preferences[key as Preferences.Key<Any>] = value
        }
        if (BackupSection.AUDIO in sections && !allows(AUDIO)) {
            val shared = backup.entries.firstOrNull { it.key.name == AUDIO }?.value as? String
            val key = stringPreferencesKey(AUDIO)
            if (shared != null) preferences[key] = SharedAudioSettings.with(preferences[key], shared)
        }
        if (BackupSection.GENERAL in sections && languages.isNotEmpty()) {
            val stored = backup.filterKeys { it.name in profile }
            val saved = if (stored.keys.none { it.name == LanguageProfiles.TURNED_ON.name }) {
                null
            } else {
                LanguageProfiles.read(mutablePreferencesOf().apply { stored.forEach { (key, value) -> this[key as Preferences.Key<Any>] = value } })
            }
            preferences.remove(LanguageProfiles.FIRST_RUN)
            LanguageProfiles.write(preferences, BackupLanguages.merged(current, saved, languages))
        }
        if (BackupSection.TRANSLATION in sections) TranslationSettingsRepository.keepButtonOn(preferences)
    }

    private const val TYPE = "type"
    private const val VALUE = "value"
}

/**
 * A dictionary as a backup keeps it: its registry entry without the local id and directory.
 *
 * @property files whether its files are in the archive.
 * @property bytes the size of its files; 0 when they are not in the archive or the backup is older.
 */
@Serializable
data class BackupDictionary(
    val title: String,
    val revision: String,
    val kind: String,
    val sourceLanguage: String? = null,
    val targetLanguage: String? = null,
    val frequencyMode: String? = null,
    val enabled: Boolean,
    val priority: Int,
    val termCount: Long = 0,
    val frequencyCount: Long = 0,
    val pitchCount: Long = 0,
    val kanjiCount: Long = 0,
    val mediaCount: Long = 0,
    val isUpdatable: Boolean = false,
    val indexUrl: String? = null,
    val downloadUrl: String? = null,
    val author: String? = null,
    val url: String? = null,
    val description: String? = null,
    val attribution: String? = null,
    val bundled: Boolean = false,
    val importedAt: Long = 0,
    val installRoute: String? = null,
    val files: Boolean = false,
    val bytes: Long = 0,
) {
    /** A registry entry for [directory]; the id is left for the registry to assign. */
    fun toEntity(directory: String): DictionaryEntity = DictionaryEntity(
        title = title,
        revision = revision,
        kind = DictionaryKind.entries.firstOrNull { it.name == kind } ?: DictionaryKind.TERM,
        sourceLanguage = sourceLanguage,
        targetLanguage = targetLanguage,
        frequencyMode = frequencyMode,
        enabled = enabled,
        priority = priority,
        directory = directory,
        termCount = termCount,
        frequencyCount = frequencyCount,
        pitchCount = pitchCount,
        kanjiCount = kanjiCount,
        mediaCount = mediaCount,
        isUpdatable = isUpdatable,
        indexUrl = indexUrl,
        downloadUrl = downloadUrl,
        author = author,
        url = url,
        description = description,
        attribution = attribution,
        bundled = bundled,
        importedAt = importedAt,
        installRoute = installRoute?.let { raw -> DownloadRouteKind.entries.firstOrNull { it.name == raw } },
    )

    companion object {
        fun of(entity: DictionaryEntity, files: Boolean, bytes: Long = 0) = BackupDictionary(
            title = entity.title,
            revision = entity.revision,
            kind = entity.kind.name,
            sourceLanguage = entity.sourceLanguage,
            targetLanguage = entity.targetLanguage,
            frequencyMode = entity.frequencyMode,
            enabled = entity.enabled,
            priority = entity.priority,
            termCount = entity.termCount,
            frequencyCount = entity.frequencyCount,
            pitchCount = entity.pitchCount,
            kanjiCount = entity.kanjiCount,
            mediaCount = entity.mediaCount,
            isUpdatable = entity.isUpdatable,
            indexUrl = entity.indexUrl,
            downloadUrl = entity.downloadUrl,
            author = entity.author,
            url = entity.url,
            description = entity.description,
            attribution = entity.attribution,
            bundled = entity.bundled,
            importedAt = entity.importedAt,
            installRoute = entity.installRoute?.name,
            files = files,
            bytes = bytes,
        )
    }
}

/**
 * @property dictionaries in priority order.
 * @property sortDictionary title of the frequency dictionary chosen for sorting Japanese, the only one older versions
 *   read.
 * @property sortDictionaries titles of the frequency dictionaries chosen for sorting, by language code; a backup of an
 *   older version has only [sortDictionary].
 */
@Serializable
data class BackupDictionaryList(
    val dictionaries: List<BackupDictionary>,
    val sortDictionary: String? = null,
    val sortDictionaries: Map<String, String> = emptyMap(),
) {
    /** The title of [language]'s sort dictionary. */
    fun sortDictionary(language: Language): String? =
        sortDictionaries[language.code] ?: sortDictionary.takeIf { language == Language.JAPANESE }
}

/**
 * @property updated every installed dictionary with its new priority, switch and languages.
 * @property missing titles in the backup that are not installed.
 */
data class DictionaryListOutcome(val updated: List<DictionaryEntity>, val missing: List<String>)

object BackupDictionaries {
    /**
     * Applies the backup's order, switches and languages to the [installed] dictionaries. A dictionary is matched
     * by title, else by a title that differs only in its revision mark. Installed ones the backup does not list
     * keep their relative order after the listed ones.
     */
    fun applyList(installed: List<DictionaryEntity>, backup: List<BackupDictionary>): DictionaryListOutcome {
        val left = installed.sortedWith(compareBy({ it.priority }, { it.id })).toMutableList()
        val listed = mutableListOf<DictionaryEntity>()
        val missing = mutableListOf<String>()
        for (entry in backup.sortedBy { it.priority }) {
            val match = match(left, entry.title)
            if (match == null) {
                missing += entry.title
                continue
            }
            left -= match
            listed += match.copy(
                enabled = entry.enabled,
                sourceLanguage = entry.sourceLanguage,
                targetLanguage = entry.targetLanguage.takeIf { match.kind.hasTarget },
            )
        }
        val updated = (listed + left).mapIndexed { index, dictionary -> dictionary.copy(priority = index) }
        return DictionaryListOutcome(updated, missing)
    }

    /** The installed dictionary a backup title stands for. */
    fun match(installed: List<DictionaryEntity>, title: String): DictionaryEntity? =
        installed.firstOrNull { it.title == title }
            ?: installed.filter { dictionaryKey(it.title) == dictionaryKey(title) }.singleOrNull()
}
