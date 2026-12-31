package com.vpr.screenlate.core.anki.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.common.settings.preferenceKey
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Where a duplicate is searched for, as in Yomitan. */
enum class DuplicateScope {
    COLLECTION,
    DECK,

    /** The target deck's top-level deck and all its subdecks. */
    DECK_ROOT,
}

/** What happens when the note being added already exists, as in Yomitan. */
@Serializable(with = DuplicateBehaviorSerializer::class)
enum class DuplicateBehavior {
    /** The ➕ button becomes 📖, which opens the existing note; holding it adds anyway. */
    PREVENT,

    /** The existing note's fields are updated according to each field's [OverwriteMode]. */
    OVERWRITE,

    /** Another note is added anyway. */
    NEW,
}

/**
 * Stores [DuplicateBehavior] by name, mapping the legacy `APPEND` mode to [DuplicateBehavior.OVERWRITE] and unknown
 * values to [DuplicateBehavior.PREVENT].
 */
internal object DuplicateBehaviorSerializer : KSerializer<DuplicateBehavior> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.vpr.screenlate.core.anki.settings.DuplicateBehavior", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: DuplicateBehavior) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): DuplicateBehavior = when (val name = decoder.decodeString()) {
        "APPEND" -> DuplicateBehavior.OVERWRITE
        else -> DuplicateBehavior.entries.firstOrNull { it.name == name } ?: DuplicateBehavior.PREVENT
    }
}

/** How a field of an existing note changes when a duplicate overwrites it (Yomitan's per-field overwrite modes). */
@Serializable(with = OverwriteModeSerializer::class)
enum class OverwriteMode {
    /** Keep the existing value unless it is empty. */
    COALESCE,

    /** Take the new value unless it is empty. */
    COALESCE_NEW,
    OVERWRITE,
    SKIP,
    APPEND,
    PREPEND,
    ;

    fun apply(existing: String, new: String): String = when (this) {
        COALESCE -> existing.ifEmpty { new }
        COALESCE_NEW -> new.ifEmpty { existing }
        OVERWRITE -> new
        SKIP -> existing
        APPEND -> merge(existing, new, prepend = false)
        PREPEND -> merge(existing, new, prepend = true)
    }

    private fun merge(existing: String, new: String, prepend: Boolean): String {
        if (existing.isEmpty()) return new
        if (new.isEmpty()) return existing
        if (isMediaOrGroup(existing) || isMediaOrGroup(new)) {
            if (existing.contains(new)) return existing
            return if (prepend) new + existing else existing + new
        }
        val segments = existing.split(BR_REGEX)
        if (segments.any { it.trim() == new.trim() }) return existing
        return if (prepend) "$new<br>$existing" else "$existing<br>$new"
    }

    private fun isMediaOrGroup(text: String): Boolean {
        val trimmed = text.trim()
        return (trimmed.startsWith("<img") && trimmed.endsWith(">")) ||
            (trimmed.startsWith("[sound:") && trimmed.endsWith("]")) ||
            (trimmed.startsWith("<span class=\"group\"") && trimmed.endsWith("</span>"))
    }

    companion object {
        private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Stores [OverwriteMode] by name. The modes are map values, which `coerceInputValues` does not cover: a mode this
 * version does not know reads as [OverwriteMode.COALESCE] instead of failing, and resetting, all Anki settings.
 */
internal object OverwriteModeSerializer : KSerializer<OverwriteMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.vpr.screenlate.core.anki.settings.OverwriteMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: OverwriteMode) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): OverwriteMode {
        val name = decoder.decodeString()
        return OverwriteMode.entries.firstOrNull { it.name == name } ?: OverwriteMode.COALESCE
    }
}

/** Field templates and overwrite modes of one note type, kept while another note type is selected. */
@Serializable
data class NoteTemplate(
    val fields: Map<String, String> = emptyMap(),
    val overwriteModes: Map<String, OverwriteMode> = emptyMap(),
)

/** Destination target of a flashcard export profile. */
@Serializable
enum class FlashcardProfileKind { ANKI, NAMINORI }

/** Configuration specific to a Naminori profile (Japanese only). */
@Serializable
data class NaminoriProfileConfig(
    /** Target personal deck UUID from GET /api/v1/vocab/decks; null = Naminori account default deck. */
    val deckId: String? = null,
    val deckName: String? = null,
    // Media-only switches (Naminori API accepts only /api/media/... paths here).
    val includeScreenshot: Boolean = true,
    val includeWordAudio: Boolean = true,
    val includeSentenceAudio: Boolean = true,
    // Editable prefilled text-marker templates (HTML stripped to plain text before sending).
    val wordTemplate: String = "{expression}",
    val readingTemplate: String = "{reading}",
    val fallbackMeaningTemplate: String = "{glossary-plain-no-dictionary}",
    val customMeaningEnabled: Boolean = true,
    val customMeaningTemplate: String = "{popup-selection-text}",
    val sentenceEnabled: Boolean = true,
    val sentenceTemplate: String = "{sentence}",
    val sourceTitleEnabled: Boolean = true,
    val sourceTitleTemplate: String = "{document-title}",
    /** Tracks whether a token was saved previously so Keystore/backup loss reports Broken instead of NotConfigured. */
    val tokenPreviouslyConfigured: Boolean = false,
) {
    fun textTemplates(): List<String> = buildList {
        add(wordTemplate)
        add(readingTemplate)
        add(fallbackMeaningTemplate)
        if (customMeaningEnabled) add(customMeaningTemplate)
        if (sentenceEnabled) add(sentenceTemplate)
        if (sourceTitleEnabled) add(sourceTitleTemplate)
    }

    companion object {
        fun defaults(): NaminoriProfileConfig = NaminoriProfileConfig()
    }
}

/** One export profile belonging to a language. */
@Serializable
data class FlashcardProfile(
    val id: String,
    val name: String,
    val kind: FlashcardProfileKind = FlashcardProfileKind.ANKI,
    // AnkiDroid destination fields (used when kind == ANKI)
    val deckId: Long? = null,
    val deckName: String? = null,
    val modelId: Long? = null,
    val modelName: String? = null,
    val fields: Map<String, String> = emptyMap(),
    val overwriteModes: Map<String, OverwriteMode> = emptyMap(),
    // Shared per-profile behavior
    val tags: String = AnkiSettings.DEFAULT_TAGS,
    val duplicateCheck: Boolean = true,
    val duplicateScope: DuplicateScope = DuplicateScope.COLLECTION,
    val duplicateScopeDeckOnly: Boolean = true,
    val duplicateAllModels: Boolean = false,
    val duplicateBehavior: DuplicateBehavior = DuplicateBehavior.PREVENT,
    val pronunciationColorsInAnki: Boolean = false,
    val screenshotByDefault: Boolean = false,
    // Naminori destination fields (used when kind == NAMINORI)
    val naminori: NaminoriProfileConfig = NaminoriProfileConfig(),
) {
    /** Whether this profile has enough configuration to export (token presence checked separately for Naminori). */
    val configured: Boolean
        get() = when (kind) {
            FlashcardProfileKind.ANKI -> deckId != null && modelId != null && fields.values.any { it.isNotBlank() }
            FlashcardProfileKind.NAMINORI -> naminori.wordTemplate.isNotBlank() && naminori.readingTemplate.isNotBlank()
        }

    fun usedMarkers(): Set<String> = when (kind) {
        FlashcardProfileKind.ANKI -> fields.values.flatMapTo(mutableSetOf()) { FieldTemplate.markersIn(it) }
        FlashcardProfileKind.NAMINORI -> buildSet {
            naminori.textTemplates().forEach { addAll(FieldTemplate.markersIn(it)) }
            if (naminori.includeScreenshot) add("screenshot")
            if (naminori.includeWordAudio) add("audio")
            if (naminori.includeSentenceAudio) add(FieldTemplate.SENTENCE_AUDIO)
        }
    }

    fun usesMarker(marker: String): Boolean = configured && marker in usedMarkers()

    fun displayName(fallbackAnki: String = "Anki", fallbackNaminori: String = "Naminori"): String =
        name.trim().ifEmpty {
            when (kind) {
                FlashcardProfileKind.ANKI -> deckName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: modelName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallbackAnki
                FlashcardProfileKind.NAMINORI -> fallbackNaminori
            }
        }

    internal fun effectiveForTarget(): FlashcardProfile = copy(
        name = "",
        deckName = null,
        modelName = null,
        screenshotByDefault = false,
        fields = fields.toMap(),
        overwriteModes = overwriteModes.toMap(),
        naminori = naminori.copy(deckName = null),
    )

    internal fun toLegacyAnkiSettings(savedTemplates: Map<String, NoteTemplate> = emptyMap()): AnkiSettings =
        AnkiSettings(
            deckId = deckId,
            deckName = deckName,
            modelId = modelId,
            modelName = modelName,
            fields = fields,
            overwriteModes = overwriteModes,
            savedTemplates = savedTemplates,
            tags = tags,
            duplicateCheck = duplicateCheck,
            duplicateScope = duplicateScope,
            duplicateScopeDeckOnly = duplicateScopeDeckOnly,
            pronunciationColorsInAnki = pronunciationColorsInAnki,
            duplicateAllModels = duplicateAllModels,
            duplicateBehavior = duplicateBehavior,
            screenshotByDefault = screenshotByDefault,
        )

    companion object {
        /** Creates an Anki profile with current defaults, independently of stored profile decoding. */
        fun newAnki(id: String = LanguageFlashcardSettings.DEFAULT_PROFILE_ID): FlashcardProfile = FlashcardProfile(
            id = id,
            name = "",
            screenshotByDefault = true,
        )

        fun newNaminori(
            id: String = LanguageFlashcardSettings.NAMINORI_PROFILE_ID,
            name: String = "Naminori",
        ): FlashcardProfile = FlashcardProfile(
            id = id,
            name = name,
            kind = FlashcardProfileKind.NAMINORI,
            tags = "",
            duplicateCheck = true,
            screenshotByDefault = false,
            naminori = NaminoriProfileConfig(),
        )
    }
}

/** Per-language flashcard settings stored under the existing `anki_settings` key. */
@Serializable
data class LanguageFlashcardSettings(
    val version: Int = SCHEMA_VERSION,
    val activeProfileId: String? = null,
    val profiles: List<FlashcardProfile> = emptyList(),
    /** Legacy/per-model template cache for Anki note type switching within a profile. */
    val savedTemplates: Map<String, NoteTemplate> = emptyMap(),
) {
    val activeProfile: FlashcardProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    fun profile(id: String): FlashcardProfile? = profiles.firstOrNull { it.id == id }

    fun hasNaminori(): Boolean = profiles.any { it.kind == FlashcardProfileKind.NAMINORI }

    fun usesMarker(marker: String): Boolean = activeProfile?.usesMarker(marker) == true

    companion object {
        const val SCHEMA_VERSION = 2
        const val DEFAULT_PROFILE_ID = "default"
        const val NAMINORI_PROFILE_ID = "naminori"

        fun disambiguateName(base: String, existingNames: Collection<String>): String {
            val clean = base.trim().ifEmpty { "Anki" }
            val existing = existingNames.mapTo(hashSetOf()) { it.trim().lowercase() }
            if (clean.lowercase() !in existing) return clean
            var index = 2
            while (true) {
                val candidate = "$clean ($index)"
                if (candidate.lowercase() !in existing) return candidate
                index++
            }
        }
    }
}

/** Last successfully added or updated flashcard across AnkiDroid and Naminori. */
@Serializable
sealed interface LastSavedNote {
    @Serializable
    data class Anki(val noteId: Long) : LastSavedNote

    @Serializable
    data class Naminori(
        val cardId: String,
        val deckId: String? = null,
        val deckName: String? = null,
    ) : LastSavedNote
}

/**
 * Legacy v1 note export settings (retained for lossless v1→v2 migration and compatibility callers).
 */
@Serializable
data class AnkiSettings(
    val deckId: Long? = null,
    val deckName: String? = null,
    val modelId: Long? = null,
    val modelName: String? = null,
    val fields: Map<String, String> = emptyMap(),
    val overwriteModes: Map<String, OverwriteMode> = emptyMap(),
    val savedTemplates: Map<String, NoteTemplate> = emptyMap(),
    val tags: String = DEFAULT_TAGS,
    val duplicateCheck: Boolean = true,
    val duplicateScope: DuplicateScope = DuplicateScope.COLLECTION,
    val duplicateScopeDeckOnly: Boolean = true,
    val pronunciationColorsInAnki: Boolean = false,
    val duplicateAllModels: Boolean = false,
    val duplicateBehavior: DuplicateBehavior = DuplicateBehavior.PREVENT,
    val screenshotByDefault: Boolean = false,
) {
    val configured: Boolean get() = deckId != null && modelId != null && fields.values.any { it.isNotBlank() }

    fun usesMarker(marker: String): Boolean =
        configured && fields.values.any { marker in FieldTemplate.markersIn(it) }

    internal fun hasProfileData(): Boolean =
        deckId != null ||
            deckName != null ||
            modelId != null ||
            modelName != null ||
            fields.isNotEmpty() ||
            overwriteModes.isNotEmpty() ||
            tags != DEFAULT_TAGS ||
            !duplicateCheck ||
            duplicateScope != DuplicateScope.COLLECTION ||
            !duplicateScopeDeckOnly ||
            pronunciationColorsInAnki ||
            duplicateAllModels ||
            duplicateBehavior != DuplicateBehavior.PREVENT ||
            screenshotByDefault

    internal fun toProfile(id: String = LanguageFlashcardSettings.DEFAULT_PROFILE_ID): FlashcardProfile =
        FlashcardProfile(
            id = id,
            name = deckName ?: modelName ?: "",
            kind = FlashcardProfileKind.ANKI,
            deckId = deckId,
            deckName = deckName,
            modelId = modelId,
            modelName = modelName,
            fields = fields,
            overwriteModes = overwriteModes,
            tags = tags,
            duplicateCheck = duplicateCheck,
            duplicateScope = duplicateScope,
            duplicateScopeDeckOnly = duplicateScopeDeckOnly,
            duplicateAllModels = duplicateAllModels,
            duplicateBehavior = duplicateBehavior,
            pronunciationColorsInAnki = pronunciationColorsInAnki,
            screenshotByDefault = screenshotByDefault,
        )

    companion object {
        const val DEFAULT_TAGS = "screenlate"
    }
}

/** Flashcard settings per language: each language holds one or more export profiles, starting empty. */
@Singleton
class AnkiSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    // A value this version does not know (settings of a newer version) falls back to its default instead of
    // failing the whole object, which would reset every setting.
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    internal fun decodeLanguageSettings(rawJson: String, language: Language): LanguageFlashcardSettings? {
        val element = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject ?: return null
        val decoded = if ("profiles" in element) {
            runCatching { json.decodeFromString<LanguageFlashcardSettings>(rawJson) }.getOrNull() ?: return null
        } else {
            val legacy = runCatching { json.decodeFromString<AnkiSettings>(rawJson) }.getOrNull() ?: return null
            val profiles = if (legacy.hasProfileData()) listOf(legacy.toProfile()) else emptyList()
            LanguageFlashcardSettings(
                version = LanguageFlashcardSettings.SCHEMA_VERSION,
                activeProfileId = profiles.firstOrNull()?.id,
                profiles = profiles,
                savedTemplates = legacy.savedTemplates,
            )
        }
        return normalize(decoded, language)
    }

    private fun normalize(settings: LanguageFlashcardSettings, language: Language): LanguageFlashcardSettings {
        val seenIds = HashSet<String>()
        var hasNaminori = false
        val normalizedProfiles = buildList {
            for (profile in settings.profiles) {
                if (profile.kind == FlashcardProfileKind.NAMINORI) {
                    if (language != Language.JAPANESE || hasNaminori) continue
                    hasNaminori = true
                }
                val id = profile.id.trim().ifEmpty { continue }
                if (!seenIds.add(id)) continue
                val migrated = if (profile.kind == FlashcardProfileKind.ANKI) {
                    val migratedFields = profile.fields.mapValues { (_, v) -> FieldTemplate.migrateLegacyClipboardImage(v) }
                    if (migratedFields == profile.fields) profile else profile.copy(fields = migratedFields)
                } else {
                    profile
                }
                add(if (migrated.id == id) migrated else migrated.copy(id = id))
            }
        }
        val migratedSaved = settings.savedTemplates.mapValues { (_, tmpl) ->
            val migratedFields = tmpl.fields.mapValues { (_, v) -> FieldTemplate.migrateLegacyClipboardImage(v) }
            if (migratedFields == tmpl.fields) tmpl else tmpl.copy(fields = migratedFields)
        }
        val activeId = settings.activeProfileId?.takeIf { id -> normalizedProfiles.any { it.id == id } }
            ?: normalizedProfiles.firstOrNull()?.id
        return settings.copy(
            version = LanguageFlashcardSettings.SCHEMA_VERSION,
            activeProfileId = activeId,
            profiles = normalizedProfiles,
            savedTemplates = migratedSaved,
        )
    }

    private fun decodeOrEmpty(raw: String?, language: Language): LanguageFlashcardSettings =
        raw?.let { decodeLanguageSettings(it, language) } ?: LanguageFlashcardSettings()

    private fun readLanguageSettings(prefs: Preferences, language: Language): LanguageFlashcardSettings =
        decodeOrEmpty(prefs[key(language)], language)

    fun languageSettings(language: Language): Flow<LanguageFlashcardSettings> {
        val prefKey = key(language)
        return dataStore.data
            .map { it[prefKey] }
            .distinctUntilChanged()
            .map { decodeOrEmpty(it, language) }
            .distinctUntilChanged()
    }

    /** The settings as last read, for a screen's first frame; null before the first read. */
    fun cachedLanguageSettings(language: Language): LanguageFlashcardSettings? =
        dataStore.cached { readLanguageSettings(it, language) }

    suspend fun currentLanguageSettings(language: Language): LanguageFlashcardSettings =
        languageSettings(language).first()

    suspend fun updateLanguageSettings(
        language: Language,
        transform: (LanguageFlashcardSettings) -> LanguageFlashcardSettings,
    ) {
        dataStore.edit { prefs ->
            val previous = readLanguageSettings(prefs, language)
            val updated = normalize(transform(previous), language)
            prefs[key(language)] = json.encodeToString(LanguageFlashcardSettings.serializer(), updated)
            val deletedNaminori = previous.profiles.any {
                it.kind == FlashcardProfileKind.NAMINORI && updated.profile(it.id)?.kind != FlashcardProfileKind.NAMINORI
            }
            if (deletedNaminori && readLastSavedNote(prefs) is LastSavedNote.Naminori) {
                prefs.remove(LAST_SAVED_NOTE_JSON)
            }
        }
    }

    suspend fun setActiveProfile(language: Language, profileId: String) {
        updateLanguageSettings(language) { settings ->
            if (settings.profiles.any { it.id == profileId }) {
                settings.copy(activeProfileId = profileId)
            } else {
                settings
            }
        }
    }

    suspend fun allLanguageSettings(languages: Iterable<Language> = Language.entries): Map<Language, LanguageFlashcardSettings> {
        val prefs = dataStore.data.first()
        return languages.associateWith { readLanguageSettings(prefs, it) }
    }

    fun allLanguageSettingsFlow(languages: Iterable<Language> = Language.entries): Flow<Map<Language, LanguageFlashcardSettings>> =
        dataStore.data.map { prefs -> languages.associateWith { readLanguageSettings(prefs, it) } }

    fun cachedAllLanguageSettings(languages: Iterable<Language> = Language.entries): Map<Language, LanguageFlashcardSettings>? =
        dataStore.cached { prefs -> languages.associateWith { readLanguageSettings(prefs, it) } }

    private fun legacyProjection(langSettings: LanguageFlashcardSettings): AnkiSettings {
        val profile = langSettings.activeProfile?.takeIf { it.kind == FlashcardProfileKind.ANKI }
            ?: langSettings.profiles.firstOrNull { it.kind == FlashcardProfileKind.ANKI }
        return profile?.toLegacyAnkiSettings(langSettings.savedTemplates)
            ?: AnkiSettings(savedTemplates = langSettings.savedTemplates)
    }

    private fun readLegacyProjection(prefs: Preferences, language: Language): AnkiSettings =
        legacyProjection(readLanguageSettings(prefs, language))

    fun settings(language: Language): Flow<AnkiSettings> =
        languageSettings(language).map(::legacyProjection).distinctUntilChanged()

    /** The settings as last read, for a screen's first frame; null before the first read. */
    fun cachedSettings(language: Language): AnkiSettings? = dataStore.cached { readLegacyProjection(it, language) }

    suspend fun current(language: Language): AnkiSettings = settings(language).first()

    suspend fun update(language: Language, transform: (AnkiSettings) -> AnkiSettings) {
        updateLanguageSettings(language) { langSettings ->
            val targetProfile = langSettings.activeProfile?.takeIf { it.kind == FlashcardProfileKind.ANKI }
                ?: langSettings.profiles.firstOrNull { it.kind == FlashcardProfileKind.ANKI }
            val currentLegacy = targetProfile?.toLegacyAnkiSettings(langSettings.savedTemplates)
                ?: AnkiSettings(savedTemplates = langSettings.savedTemplates)
            val updatedLegacy = transform(currentLegacy)
            val updatedProfile = updatedLegacy.toProfile(
                id = targetProfile?.id ?: LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
            ).let { p ->
                if (targetProfile != null && targetProfile.name.isNotBlank()) p.copy(name = targetProfile.name) else p
            }
            val nextProfiles = if (targetProfile != null) {
                langSettings.profiles.map { if (it.id == targetProfile.id) updatedProfile else it }
            } else if (updatedLegacy.hasProfileData()) {
                langSettings.profiles + updatedProfile
            } else {
                langSettings.profiles
            }
            val nextActive = langSettings.activeProfileId ?: updatedProfile.id.takeIf { nextProfiles.isNotEmpty() }
            langSettings.copy(
                activeProfileId = nextActive,
                profiles = nextProfiles,
                savedTemplates = updatedLegacy.savedTemplates,
            )
        }
    }

    private fun readLastSavedNote(prefs: Preferences): LastSavedNote? {
        val raw = prefs[LAST_SAVED_NOTE_JSON]
        if (raw != null) {
            runCatching { json.decodeFromString(LastSavedNote.serializer(), raw) }.getOrNull()?.let { return it }
        }
        return prefs[LAST_SAVED_NOTE]?.let(LastSavedNote::Anki)
    }

    private fun readLastSavedAnkiNoteId(prefs: Preferences): Long? =
        prefs[LAST_SAVED_NOTE] ?: (readLastSavedNote(prefs) as? LastSavedNote.Anki)?.noteId

    fun cachedLastSavedNote(): LastSavedNote? = dataStore.cached(::readLastSavedNote)

    suspend fun lastSavedNote(): LastSavedNote? = readLastSavedNote(dataStore.data.first())

    suspend fun rememberSavedNote(note: LastSavedNote) {
        dataStore.edit { prefs ->
            prefs[LAST_SAVED_NOTE_JSON] = json.encodeToString(LastSavedNote.serializer(), note)
            if (note is LastSavedNote.Anki) {
                prefs[LAST_SAVED_NOTE] = note.noteId
            }
        }
    }

    suspend fun forgetSavedNote(note: LastSavedNote) {
        dataStore.edit { prefs ->
            if (readLastSavedNote(prefs) == note) {
                prefs.remove(LAST_SAVED_NOTE_JSON)
            }
            if (note is LastSavedNote.Anki && prefs[LAST_SAVED_NOTE] == note.noteId) {
                prefs.remove(LAST_SAVED_NOTE)
            }
        }
    }

    /** A remote save can finish after the profile was removed. */
    suspend fun rememberSavedNaminoriNote(
        language: Language,
        profileId: String,
        note: LastSavedNote.Naminori,
        tokenStillCurrent: () -> Boolean = { true },
    ) {
        dataStore.edit { prefs ->
            if (tokenStillCurrent() && readLanguageSettings(prefs, language).profile(profileId)?.kind == FlashcardProfileKind.NAMINORI) {
                prefs[LAST_SAVED_NOTE_JSON] = json.encodeToString(LastSavedNote.serializer(), note)
            }
        }
    }

    suspend fun clearLastSavedNote() {
        dataStore.edit { prefs ->
            prefs.remove(LAST_SAVED_NOTE_JSON)
            prefs.remove(LAST_SAVED_NOTE)
        }
    }

    fun cachedLastSavedNoteId(): Long? = dataStore.cached(::readLastSavedAnkiNoteId)

    suspend fun lastSavedNoteId(): Long? = readLastSavedAnkiNoteId(dataStore.data.first())

    suspend fun rememberSavedNote(id: Long) = rememberSavedNote(LastSavedNote.Anki(id))

    suspend fun forgetSavedNote(id: Long) = forgetSavedNote(LastSavedNote.Anki(id))

    companion object {
        /** Name of the preference key; other languages than Japanese add their code (see [preferenceKey]). */
        const val KEY = "anki_settings"
        const val LAST_SAVED_NOTE_JSON_KEY = "flashcard_last_saved_note"
        const val LAST_SAVED_NOTE_LEGACY_KEY = "anki_last_added_note"

        private val LAST_SAVED_NOTE = longPreferencesKey(LAST_SAVED_NOTE_LEGACY_KEY)
        private val LAST_SAVED_NOTE_JSON = stringPreferencesKey(LAST_SAVED_NOTE_JSON_KEY)
        private val LANGUAGE_KEYS = ConcurrentHashMap<Language, Preferences.Key<String>>()
        private fun key(language: Language): Preferences.Key<String> =
            LANGUAGE_KEYS.computeIfAbsent(language) { stringPreferencesKey(it.preferenceKey(KEY)) }
    }
}
