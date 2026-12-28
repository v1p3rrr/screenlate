package com.vpr.screenlate.yomitan

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.dictionary.api.registry.dictionaryKey
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiBackend
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.settings.AnkiSettings
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.NoteTemplate
import java.util.UUID
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.keptTermDictionaries
import com.vpr.screenlate.dictionary.api.settings.LookupSettings
import com.vpr.screenlate.dictionary.api.settings.LookupSettingsRepository
import com.vpr.screenlate.overlay.fonts.PopupFonts
import com.vpr.screenlate.overlay.settings.PopupAppearance
import com.vpr.screenlate.overlay.settings.PopupAppearanceRepository
import com.vpr.screenlate.settings.PopupAppearanceViewModel
import javax.inject.Inject

enum class YomitanSection { DICTIONARIES, ANKI, AUDIO, LOOKUP, APPEARANCE }

/**
 * What an import applied and what it had to skip, per section.
 *
 * @property language the language whose settings were changed, named when several are turned on or it is not the
 *   active one.
 */
data class ImportSummary(
    val language: Language? = null,
    val dictionaries: DictionaryOutcome? = null,
    val anki: AnkiOutcome? = null,
    val audio: AudioOutcome? = null,
    val lookup: LookupOutcome? = null,
    val appearance: AppearanceOutcome? = null,
)

/**
 * @property missing dictionaries of the profile that are not installed here.
 * @property sortMissing the sort frequency dictionary when it is not installed.
 * @property keptOn dictionaries the profile switches off that stay on, as a language would have none with definitions.
 */
data class DictionaryOutcome(
    val matched: Int,
    val missing: List<String>,
    val sortDictionary: String?,
    val sortMissing: String?,
    val keptOn: List<String> = emptyList(),
)

/**
 * @property unavailable AnkiDroid could not be asked; the templates were kept for when the note type is chosen.
 * @property droppedFields fields of the Yomitan template that the note type does not have.
 * @property savedModels other card formats, kept as templates of their note types.
 */
data class AnkiOutcome(
    val deck: String?,
    val deckMissing: String?,
    val model: String?,
    val modelMissing: String?,
    val unavailable: Boolean,
    val droppedFields: List<String>,
    val savedModels: List<String>,
    val importedProfiles: List<String> = emptyList(),
)

data class AudioOutcome(val sources: Int, val unknown: List<String>, val disabledInYomitan: Boolean)

/** @property importedReplacements number of text replacement rules imported from the profile. */
data class LookupOutcome(val scanLength: Int?, val maxResults: Int?, val importedReplacements: Int)

/**
 * @property cssLines lines of the imported custom popup CSS; 0 when the profile has none.
 * @property cssIssues syntax problems and missing fonts in that CSS.
 * @property fontFamily Yomitan's font family, which is not imported (desktop fonts are not on the phone).
 */
data class AppearanceOutcome(val fontSize: Int?, val cssLines: Int, val cssIssues: Int, val fontFamily: String?)

/** Applies one profile of a Yomitan settings export; every applied setting stays editable in the app. */
class YomitanSettingsImporter @Inject constructor(
    private val dictionaries: DictionaryRepository,
    private val lookupSettings: LookupSettingsRepository,
    private val ankiSettings: AnkiSettingsRepository,
    private val ankiDroid: AnkiBackend,
    private val notes: AnkiNotes,
    private val audioSettings: AudioSettingsRepository,
    private val appearance: PopupAppearanceRepository,
    private val fonts: PopupFonts,
    private val profiles: LanguageProfiles,
) {
    /**
     * Applies [sections] of [profile] to the settings of the profile's language; a profile without one, or with a
     * language Screenlate does not support, goes to the active language. Serbo-Croatian goes to the active one of
     * Croatian and Serbian, else to a turned-on one, else to Croatian.
     */
    suspend fun apply(profile: YomitanSettings.Profile, sections: Set<YomitanSection>): ImportSummary {
        val state = profiles.current()
        val entries = Language.of(profile.language)?.let(::listOf) ?: Language.withDictionaries(profile.language)
        val language = entries.firstOrNull { it == state.active } ?: entries.firstOrNull { it in state.turnedOn }
            ?: entries.firstOrNull() ?: state.active
        return apply(profile, sections, language).copy(language = language.takeIf { state.several || it != state.active })
    }

    private suspend fun apply(profile: YomitanSettings.Profile, sections: Set<YomitanSection>, language: Language) = ImportSummary(
        dictionaries = if (YomitanSection.DICTIONARIES in sections) applyDictionaries(profile, language) else null,
        anki = if (YomitanSection.ANKI in sections) profile.anki?.let { applyAnki(it, language) } else null,
        audio = if (YomitanSection.AUDIO in sections) profile.audio?.let { applyAudio(it, language) } else null,
        lookup = if (YomitanSection.LOOKUP in sections) applyLookup(profile, language) else null,
        appearance = if (YomitanSection.APPEARANCE in sections) applyAppearance(profile, language) else null,
    ).also { summary ->
        Log.i(
            TAG,
            "Yomitan settings imported: ${sections.joinToString()}; dictionaries ${summary.dictionaries?.matched ?: "-"} matched, " +
                "${summary.dictionaries?.missing?.size ?: "-"} missing",
        )
    }

    /** Text size and [language]'s custom CSS; an empty or oversized custom CSS in the profile keeps the current one. */
    private suspend fun applyAppearance(profile: YomitanSettings.Profile, language: Language): AppearanceOutcome {
        profile.fontSize?.let { appearance.setFontSize(it) }
        val rawCss = profile.customPopupCss
        val css = if (rawCss != null && rawCss.encodeToByteArray().size > MAX_CUSTOM_CSS_BYTES) {
            Log.w(TAG, "Skipping oversized imported custom CSS (${rawCss.length} chars)")
            null
        } else {
            rawCss
        }
        css?.let {
            appearance.setCustomCss(language, it)
            fonts.ensureLoaded()
        }
        return AppearanceOutcome(
            fontSize = profile.fontSize?.coerceIn(PopupAppearance.MIN_FONT_SIZE, PopupAppearance.MAX_FONT_SIZE),
            cssLines = css?.lines()?.count { it.isNotBlank() } ?: 0,
            cssIssues = css?.let { PopupAppearanceViewModel.cssIssues(it, language, fonts.installed.value).size } ?: 0,
            fontFamily = profile.fontFamily,
        )
    }

    /**
     * Yomitan's order within [language]'s dictionary slots, with unlisted dictionaries last within those slots; the
     * other languages keep their order and switches. The sort dictionary becomes [language]'s.
     */
    private suspend fun applyDictionaries(profile: YomitanSettings.Profile, language: Language): DictionaryOutcome {
        val installed = dictionaries.getAll().sortedBy { it.priority }
        val changes = dictionaryChanges(profile, language, installed)
        val ordered = changes.ordered
        val switches = changes.switches
        val withoutFiles = dictionaries.missingFiles().mapTo(hashSetOf()) { it.id }
        val switched = ordered.map { it.copy(enabled = switches[it.id] ?: it.enabled) }
        val kept = keptTermDictionaries(installed, switched, profiles.current().turnedOn) { it.id !in withoutFiles }
        dictionaries.reorder(ordered.map { it.id }, enabled = switches + kept.associate { it.id to true })
        val sortName = profile.sortFrequencyDictionary
        val sort = changes.sort
        sort?.let { dictionaries.setSortDictionary(language, it.id) }
        return DictionaryOutcome(
            matched = switches.size,
            missing = changes.missing,
            sortDictionary = sort?.title,
            sortMissing = sortName.takeIf { sort == null },
            keptOn = kept.map { it.title },
        )
    }

    private suspend fun applyAnki(anki: YomitanSettings.Anki, language: Language): AnkiOutcome {
        val formats = listOfNotNull(anki.main) + anki.others
        val available = ankiDroid.availability() == AnkiAvailability.READY
        val liveDecks = if (available) ankiDroid.decks() else emptyList()
        val liveModels = if (available) ankiDroid.models() else emptyList()
        val modelFieldsById = mutableMapOf<Long, List<String>>()
        for (format in formats) {
            val model = liveModels.firstOrNull { it.name == format.model }
            if (model != null && model.id !in modelFieldsById) {
                modelFieldsById[model.id] = ankiDroid.fields(model.id)
            }
        }

        val main = anki.main
        val mainDeck = if (available) liveDecks.firstOrNull { it.name == main?.deck } else null
        val mainModel = if (available) liveModels.firstOrNull { it.name == main?.model } else null
        val mainFields = mainModel?.let { modelFieldsById[it.id] }.orEmpty()
        val importedNames = mutableListOf<String>()

        ankiSettings.updateLanguageSettings(language) { existingSettings ->
            var saved = existingSettings.savedTemplates
            val existingProfiles = existingSettings.profiles.toMutableList()
            val naminoriProfiles = existingProfiles.filter { it.kind == FlashcardProfileKind.NAMINORI }
            val ankiProfiles = existingProfiles.filter { it.kind == FlashcardProfileKind.ANKI }.toMutableList()

            val defaultTemplateProfile = existingProfiles.firstOrNull { it.kind == FlashcardProfileKind.ANKI }
            val baseTags = anki.tags.joinToString(" ").ifBlank { defaultTemplateProfile?.tags ?: AnkiSettings.DEFAULT_TAGS }
            val dupCheck = anki.duplicateCheck ?: defaultTemplateProfile?.duplicateCheck ?: true
            val dupScope = anki.duplicateScope ?: defaultTemplateProfile?.duplicateScope ?: com.vpr.screenlate.core.anki.settings.DuplicateScope.COLLECTION
            val dupAllModels = anki.duplicateAllModels ?: defaultTemplateProfile?.duplicateAllModels ?: false
            val dupBehavior = anki.duplicateBehavior ?: defaultTemplateProfile?.duplicateBehavior ?: com.vpr.screenlate.core.anki.settings.DuplicateBehavior.PREVENT

            val claimedIndices = HashSet<Int>()
            var mainImportedId: String? = null
            val usedNewNames = HashSet<String>()

            formats.forEachIndexed { index, format ->
                val deck = if (available) liveDecks.firstOrNull { it.name == format.deck } else null
                val model = if (available) liveModels.firstOrNull { it.name == format.model } else null
                val fieldsList = model?.let { modelFieldsById[it.id] }.orEmpty()
                val rawName = format.name ?: format.deck ?: format.model ?: "Anki"

                val matchIndex = ankiProfiles.indices.firstOrNull { idx ->
                    idx !in claimedIndices &&
                        rawName.lowercase() !in usedNewNames &&
                        ankiProfiles[idx].name.equals(rawName, ignoreCase = true)
                }
                val resolvedName = if (matchIndex != null) {
                    usedNewNames += rawName.lowercase()
                    rawName
                } else {
                    val otherNames = ankiProfiles.map { it.name } + naminoriProfiles.map { it.name } + usedNewNames
                    LanguageFlashcardSettings.disambiguateName(rawName, otherNames).also {
                        usedNewNames += it.lowercase()
                    }
                }
                importedNames += resolvedName

                val mappedFields = if (model != null && fieldsList.isNotEmpty()) {
                    fieldsList.associateWith { format.fields[it].orEmpty() }
                } else {
                    format.fields
                }
                val mappedModes = if (model != null && fieldsList.isNotEmpty()) {
                    format.overwriteModes.filterKeys { it in fieldsList }
                } else {
                    format.overwriteModes
                }
                if (format.model != null && (model == null || fieldsList.isEmpty())) {
                    saved = saved + (format.model to NoteTemplate(format.fields, format.overwriteModes))
                } else if (model != null) {
                    saved = saved - model.name
                }

                val existingMatch = matchIndex?.let { ankiProfiles[it] }
                val profileId = existingMatch?.id ?: if (ankiProfiles.isEmpty() && index == 0) {
                    LanguageFlashcardSettings.DEFAULT_PROFILE_ID
                } else {
                    UUID.randomUUID().toString()
                }
                val importedProfile = FlashcardProfile(
                    id = profileId,
                    name = resolvedName,
                    kind = FlashcardProfileKind.ANKI,
                    deckId = deck?.id,
                    deckName = deck?.name ?: format.deck,
                    modelId = model?.id,
                    modelName = model?.name ?: format.model,
                    fields = mappedFields,
                    overwriteModes = mappedModes,
                    tags = baseTags,
                    duplicateCheck = dupCheck,
                    duplicateScope = dupScope,
                    duplicateScopeDeckOnly = existingMatch?.duplicateScopeDeckOnly ?: true,
                    duplicateAllModels = dupAllModels,
                    duplicateBehavior = dupBehavior,
                    pronunciationColorsInAnki = existingMatch?.pronunciationColorsInAnki ?: false,
                    screenshotByDefault = existingMatch?.screenshotByDefault ?: false,
                )

                if (matchIndex != null) {
                    claimedIndices += matchIndex
                    ankiProfiles[matchIndex] = importedProfile
                } else {
                    ankiProfiles += importedProfile
                }
                if (index == 0) mainImportedId = profileId
            }

            existingSettings.copy(
                activeProfileId = mainImportedId ?: existingSettings.activeProfileId,
                profiles = ankiProfiles + naminoriProfiles,
                savedTemplates = saved,
            )
        }
        notes.invalidate()
        return AnkiOutcome(
            deck = mainDeck?.name,
            deckMissing = main?.deck.takeIf { mainDeck == null },
            model = mainModel?.name,
            modelMissing = main?.model.takeIf { mainModel == null },
            unavailable = !available,
            droppedFields = if (mainModel != null && mainFields.isNotEmpty()) {
                main?.fields.orEmpty().keys.filter { it !in mainFields }
            } else {
                emptyList()
            },
            savedModels = emptyList(),
            importedProfiles = importedNames,
        )
    }

    private suspend fun applyAudio(audio: YomitanSettings.Audio, language: Language): AudioOutcome {
        audioSettings.update(language) { settings ->
            settings.copy(
                sources = if (audio.enabled) audio.sources else emptyList(),
                volume = audio.volume?.coerceIn(0, 100) ?: settings.volume,
                autoPlay = audio.autoPlay ?: settings.autoPlay,
            )
        }
        return AudioOutcome(audio.sources.size, audio.unknown, disabledInYomitan = !audio.enabled)
    }

    private suspend fun applyLookup(profile: YomitanSettings.Profile, language: Language): LookupOutcome {
        profile.scanLength?.let { lookupSettings.setScanLength(language, it) }
        profile.maxResults?.let { lookupSettings.setMaxResults(it.coerceAtLeast(1)) }
        if (profile.textReplacements.isNotEmpty()) {
            lookupSettings.setTextReplacements(language, profile.textReplacements)
        }
        return LookupOutcome(
            scanLength = profile.scanLength?.coerceIn(LookupSettings.MIN_SCAN_LENGTH, LookupSettings.MAX_SCAN_LENGTH),
            maxResults = profile.maxResults,
            importedReplacements = profile.textReplacements.size,
        )
    }
}

private const val TAG = "YomitanImport"
internal const val MAX_CUSTOM_CSS_BYTES = 256 * 1024
