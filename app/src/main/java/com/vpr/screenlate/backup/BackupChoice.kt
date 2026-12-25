package com.vpr.screenlate.backup

import androidx.compose.ui.state.ToggleableState
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.lookupDictionaryCodes
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The choice among the files of a list item (the fonts, the dictionaries): the item's mark and the files marked
 * otherwise. A file not seen before takes the item's mark.
 */
data class FileChoice(val on: Boolean, val flipped: Set<String> = emptySet()) {
    fun isOn(file: String): Boolean = on != (file in flipped)

    fun chosen(files: Collection<String>): Set<String> = files.filterTo(linkedSetOf(), ::isOn)

    /** All, none or some of [files]. */
    fun state(files: Collection<String>): ToggleableState {
        val count = files.count(::isOn)
        return when {
            count == 0 -> ToggleableState.Off
            count == files.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }

    /** Marks every file the same: on, unless all are on already. */
    fun toggleAll(files: Collection<String>): FileChoice = FileChoice(on = state(files) != ToggleableState.On)

    fun toggle(file: String, files: Collection<String>): FileChoice {
        val next = (if (file in flipped) flipped - file else flipped + file).filterTo(hashSetOf()) { it in files }
        // Every file marked otherwise: the item takes their mark, so a file added later gets it too.
        return if (files.isNotEmpty() && files.all { it in next }) FileChoice(!on) else FileChoice(on, next)
    }
}

/**
 * What goes into a backup or comes out of one.
 *
 * @property off settings sections and the dictionary list left out; fonts and dictionaries are chosen in [fonts]
 *   and [dictionaries].
 * @property dictionaries by title when creating, by index in the backup's list when restoring.
 * @property languages by code: a language left out takes out its own settings, dictionaries, fonts and recognition
 *   models.
 */
data class BackupChoice(
    val off: Set<BackupSection> = emptySet(),
    val fonts: FileChoice = FileChoice(on = true),
    val dictionaries: FileChoice = FileChoice(on = false),
    val languages: FileChoice = FileChoice(on = true),
    val sectionLanguages: Map<BackupSection, FileChoice> = emptyMap(),
) {
    /** Language choice for a per-language settings section; defaults to all languages selected. */
    fun languagesFor(section: BackupSection): FileChoice = sectionLanguages[section] ?: FileChoice(on = true)

    /** Selected language codes for [section] among [listed] languages. */
    fun selectedLanguagesFor(section: BackupSection, listed: List<BackupFile>): Set<String> {
        val codes = listed.map { it.key }
        return if (codes.size > 1) languagesFor(section).chosen(codes) else codes.toSet()
    }

    /** Toggles one language inside a per-language settings [section]. */
    fun toggleSectionLanguage(
        section: BackupSection,
        code: String,
        allCodes: List<String>,
        visibleCodes: Collection<String> = allCodes,
    ): BackupChoice {
        val next = languagesFor(section).toggle(code, allCodes)
        val updated = copy(sectionLanguages = sectionLanguages + (section to next))
        return if (visibleCodes.isNotEmpty() && next.chosen(visibleCodes).isEmpty()) {
            updated.copy(off = updated.off + section)
        } else {
            updated
        }
    }

    /**
     * Visible language codes for per-language settings sections that are narrowed or offer an expandable language list.
     * - Absent key: plain section toggle controlled only by [off].
     * - Empty list: archive-narrowed section with no remaining visible languages (hidden and excluded).
     * - Non-empty list: expandable section controlled by [off] and [languagesFor] over those codes.
     */
    fun selectableSectionLanguages(
        offered: Collection<BackupSection>,
        languages: List<BackupFile>,
        sectionLanguages: Map<BackupSection, List<BackupFile>> = emptyMap(),
        legacyManifest: BackupManifest? = null,
    ): Map<BackupSection, List<String>> {
        val selected = selectedLanguages(languages)
        return buildMap {
            for (section in offered) {
                if (section !in PER_LANGUAGE_SECTIONS) continue
                val sectionList = sectionLanguages[section] ?: languages
                val legacy = legacyManifest?.legacySectionOnlyLanguages(section).orEmpty()
                val visible = sectionList.mapNotNull { file ->
                    file.key.takeIf { it in selected || it in legacy }
                }
                when {
                    sectionList.size < languages.size && visible.isEmpty() -> put(section, emptyList())
                    sectionList.size > 1 && visible.isNotEmpty() -> put(section, visible)
                }
            }
        }
    }

    /**
     * Updates the global [languages] choice while preserving the unchecked state of any per-language section that
     * already had zero selected visible languages and now drops to an empty visible list.
     */
    fun withGlobalLanguages(
        updated: FileChoice,
        offered: Collection<BackupSection>,
        listed: List<BackupFile>,
        sectionLanguages: Map<BackupSection, List<BackupFile>> = emptyMap(),
        legacyManifest: BackupManifest? = null,
    ): BackupChoice {
        val previous = selectableSectionLanguages(offered, listed, sectionLanguages, legacyManifest)
        val next = copy(languages = updated)
        val after = next.selectableSectionLanguages(offered, listed, sectionLanguages, legacyManifest)
        val turnedOff = previous.entries.mapNotNull { (section, prevVisible) ->
            val wasVisuallyOff = section !in off && prevVisible.isNotEmpty() && languagesFor(section).chosen(prevVisible).isEmpty()
            section.takeIf { wasVisuallyOff && section !in after }
        }
        return if (turnedOff.isEmpty()) next else next.copy(off = next.off + turnedOff)
    }

    /** Updates the whole language choice of [section]. */
    fun withSectionLanguages(section: BackupSection, choice: FileChoice): BackupChoice =
        copy(sectionLanguages = sectionLanguages + (section to choice))
    /**
     * Whether the [listed] languages (keyed by code, with the size of their recognition models) are offered: several of
     * them, or one with models. Otherwise each is taken.
     */
    fun offersLanguages(listed: List<BackupFile>): Boolean = listed.size > 1 || listed.any { (it.bytes ?: 0) > 0 }

    /** The codes of the [listed] languages that are taken, without fallback dictionary codes. */
    fun selectedLanguages(listed: List<BackupFile>): Set<String> {
        val codes = listed.map { it.key }
        return if (offersLanguages(listed)) languages.chosen(codes) else codes.toSet()
    }

    /**
     * The codes of the [listed] languages that are taken, with the codes of the dictionaries they read where these
     * differ (sh for Croatian and Serbian, cs for Slovak, which falls back to Czech's).
     */
    fun chosenLanguages(listed: List<BackupFile>): Set<String> {
        val chosen = selectedLanguages(listed)
        return chosen + chosen.flatMap { Language.of(it)?.lookupDictionaryCodes.orEmpty() }
    }

    /** Whether a language taken from [listed] has recognition models, which go in or come out with it. */
    fun takesModels(listed: List<BackupFile>): Boolean {
        val chosen = chosenLanguages(listed)
        return listed.any { it.key in chosen && (it.bytes ?: 0) > 0 }
    }

    /** The [files] that are shared or belong to a language taken from [listed]. */
    fun visible(files: List<BackupFile>, listed: List<BackupFile>): List<BackupFile> {
        val chosen = chosenLanguages(listed)
        return files.filter { file -> file.languages.isEmpty() || file.languages.any { it in chosen } }
    }

    /**
     * The sections [fonts], [dictionaries], and selectable per-language masks leave something in, in the order of
     * [BackupSection].
     */
    fun sections(
        offered: Collection<BackupSection>,
        fontFiles: Collection<String>,
        dictionaryFiles: Collection<String>,
        sectionVisibleLanguages: Map<BackupSection, Collection<String>> = emptyMap(),
    ): Set<BackupSection> =
        BackupSection.entries.filterTo(linkedSetOf()) { section ->
            section in offered && when (section) {
                BackupSection.FONTS -> fonts.chosen(fontFiles).isNotEmpty()
                BackupSection.DICTIONARY_FILES -> dictionaries.chosen(dictionaryFiles).isNotEmpty()
                in PER_LANGUAGE_SECTIONS -> section !in off && sectionVisibleLanguages[section].let { visible ->
                    visible == null || languagesFor(section).chosen(visible).isNotEmpty()
                }
                else -> section !in off
            }
        }

    fun toggle(section: BackupSection): BackupChoice = copy(off = if (section in off) off - section else off + section)

    companion object {
        /** Settings sections that store per-language preferences and can narrow the global language selection. */
        val PER_LANGUAGE_SECTIONS: Set<BackupSection> = setOf(
            BackupSection.BUBBLE,
            BackupSection.LOOKUP,
            BackupSection.POPUP,
            BackupSection.ANKI,
            BackupSection.AUDIO,
        )

        /** Restoring starts with everything the backup holds. */
        val ALL = BackupChoice(dictionaries = FileChoice(on = true), languages = FileChoice(on = true))
    }
}

/** The last choice of what goes into a backup; the next backup starts from it. App state, not backed up. */
@Singleton
class BackupChoiceStore @Inject constructor(private val dataStore: DataStore<Preferences>) {
    val choice: Flow<BackupChoice> = dataStore.data.map(::read)

    suspend fun save(choice: BackupChoice) {
        dataStore.edit { preferences ->
            preferences[SECTIONS_OFF] = choice.off.mapTo(hashSetOf()) { it.name }
            preferences[FONTS_ON] = choice.fonts.on
            preferences[FONTS_FLIPPED] = choice.fonts.flipped
            preferences[DICTIONARIES_ON] = choice.dictionaries.on
            preferences[DICTIONARIES_FLIPPED] = choice.dictionaries.flipped
            preferences[LANGUAGES_ON] = choice.languages.on
            preferences[LANGUAGES_FLIPPED] = choice.languages.flipped
            val encoded = encodeSectionLanguages(choice.sectionLanguages)
            if (encoded.isEmpty()) preferences.remove(SECTION_LANGUAGES) else preferences[SECTION_LANGUAGES] = encoded
        }
    }

    companion object {
        private val SECTIONS_OFF = stringSetPreferencesKey("backup_sections_off")
        private val FONTS_ON = booleanPreferencesKey("backup_fonts_on")
        private val FONTS_FLIPPED = stringSetPreferencesKey("backup_fonts_flipped")
        private val DICTIONARIES_ON = booleanPreferencesKey("backup_dictionaries_on")
        private val DICTIONARIES_FLIPPED = stringSetPreferencesKey("backup_dictionaries_flipped")
        private val LANGUAGES_ON = booleanPreferencesKey("backup_languages_on")
        private val LANGUAGES_FLIPPED = stringSetPreferencesKey("backup_languages_flipped")
        private val SECTION_LANGUAGES = stringPreferencesKey("backup_section_languages")

        /** The keys, which the full reset clears. */
        val KEYS = setOf(
            SECTIONS_OFF, FONTS_ON, FONTS_FLIPPED, DICTIONARIES_ON, DICTIONARIES_FLIPPED,
            LANGUAGES_ON, LANGUAGES_FLIPPED, SECTION_LANGUAGES,
        ).map { it.name }.toSet()

        /** The first time every settings section, font and language is on and the dictionaries are not. */
        fun read(preferences: Preferences): BackupChoice = BackupChoice(
            off = preferences[SECTIONS_OFF].orEmpty().mapNotNullTo(hashSetOf()) { name -> BackupSection.entries.firstOrNull { it.name == name } },
            fonts = FileChoice(preferences[FONTS_ON] ?: true, preferences[FONTS_FLIPPED].orEmpty()),
            dictionaries = FileChoice(preferences[DICTIONARIES_ON] ?: false, preferences[DICTIONARIES_FLIPPED].orEmpty()),
            languages = FileChoice(preferences[LANGUAGES_ON] ?: true, preferences[LANGUAGES_FLIPPED].orEmpty()),
            sectionLanguages = decodeSectionLanguages(preferences[SECTION_LANGUAGES]),
        )

        private fun encodeSectionLanguages(map: Map<BackupSection, FileChoice>): String =
            map.entries
                .filter { (_, choice) -> !choice.on || choice.flipped.isNotEmpty() }
                .joinToString("|") { (section, choice) ->
                    "${section.name}:${if (choice.on) "1" else "0"}:${choice.flipped.sorted().joinToString(",")}"
                }

        private fun decodeSectionLanguages(raw: String?): Map<BackupSection, FileChoice> {
            if (raw.isNullOrBlank()) return emptyMap()
            return buildMap {
                for (entry in raw.split('|')) {
                    val parts = entry.split(':', limit = 3)
                    if (parts.size < 2) continue
                    val section = BackupSection.entries.firstOrNull { it.name == parts[0] } ?: continue
                    val on = parts[1] != "0"
                    val flipped = parts.getOrNull(2).orEmpty().split(',').filter { it.isNotBlank() }.toSet()
                    put(section, FileChoice(on, flipped))
                }
            }
        }
    }
}
