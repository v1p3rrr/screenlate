package com.vpr.screenlate.backup

import androidx.compose.ui.state.ToggleableState
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackupChoiceTest {
    private val files = listOf("a", "b", "c")

    @Test
    fun `a file not seen before takes the item's mark`() {
        val choice = FileChoice(on = true).toggle("a", files)
        assertThat(choice.chosen(files + "new")).containsExactly("b", "c", "new")
        assertThat(FileChoice(on = false).toggle("a", files).chosen(files + "new")).containsExactly("a")
    }

    @Test
    fun `the item shows all, none or some of its files`() {
        assertThat(FileChoice(on = true).state(files)).isEqualTo(ToggleableState.On)
        assertThat(FileChoice(on = false).state(files)).isEqualTo(ToggleableState.Off)
        assertThat(FileChoice(on = true).toggle("b", files).state(files)).isEqualTo(ToggleableState.Indeterminate)
    }

    @Test
    fun `marking every file otherwise turns the item over`() {
        var choice = FileChoice(on = true)
        files.forEach { choice = choice.toggle(it, files) }
        assertThat(choice).isEqualTo(FileChoice(on = false))
        assertThat(choice.chosen(files + "new")).isEmpty()
    }

    @Test
    fun `the item's box marks all, or clears all when all are on`() {
        val some = FileChoice(on = false).toggle("a", files)
        assertThat(some.toggleAll(files)).isEqualTo(FileChoice(on = true))
        assertThat(FileChoice(on = true).toggleAll(files)).isEqualTo(FileChoice(on = false))
    }

    @Test
    fun `files gone from the list are forgotten`() {
        val choice = FileChoice(on = true, flipped = setOf("gone")).toggle("a", files)
        assertThat(choice.flipped).containsExactly("a")
    }

    @Test
    fun `sections follow the boxes and the chosen files`() {
        val choice = BackupChoice(off = setOf(BackupSection.ANKI))
        val sections = choice.sections(BackupSection.entries, fontFiles = files, dictionaryFiles = files)
        assertThat(sections).doesNotContain(BackupSection.ANKI)
        assertThat(sections).contains(BackupSection.FONTS)
        assertThat(sections).doesNotContain(BackupSection.DICTIONARY_FILES)
        assertThat(choice.sections(BackupSection.entries, fontFiles = emptyList(), dictionaryFiles = files))
            .doesNotContain(BackupSection.FONTS)
        assertThat(BackupChoice.ALL.sections(listOf(BackupSection.POPUP, BackupSection.DICTIONARY_FILES), files, files))
            .containsExactly(BackupSection.POPUP, BackupSection.DICTIONARY_FILES).inOrder()
    }

    @Test
    fun `languages are offered when there are several or one has models`() {
        val japanese = BackupFile("ja", "Japanese", null)
        val english = BackupFile("en", "English", null)
        val choice = BackupChoice(languages = FileChoice(on = true, flipped = setOf("ja")))
        // A single language without models is always taken, whatever an earlier choice said.
        assertThat(choice.offersLanguages(listOf(japanese))).isFalse()
        assertThat(choice.chosenLanguages(listOf(japanese))).containsExactly("ja")
        assertThat(choice.offersLanguages(listOf(japanese.copy(bytes = 10)))).isTrue()
        assertThat(choice.chosenLanguages(listOf(japanese.copy(bytes = 10)))).isEmpty()
        assertThat(choice.chosenLanguages(listOf(japanese, english))).containsExactly("en")
    }

    @Test
    fun `files of a language left out are not offered`() {
        val languages = listOf(BackupFile("ja", "Japanese", 10), BackupFile("en", "English", null))
        val files = listOf(BackupFile("a", "A", 1, listOf("ja")), BackupFile("b", "B", 1, listOf("en")), BackupFile("c", "C", 1))
        val withoutJapanese = BackupChoice(languages = FileChoice(on = true).toggle("ja", listOf("ja", "en")))
        assertThat(withoutJapanese.visible(files, languages).map { it.key }).containsExactly("b", "c").inOrder()
        assertThat(withoutJapanese.takesModels(languages)).isFalse()
        assertThat(BackupChoice().visible(files, languages).map { it.key }).containsExactly("a", "b", "c").inOrder()
        assertThat(BackupChoice().takesModels(languages)).isTrue()
    }

    @Test
    fun `a font of two languages is offered while either is taken`() {
        val languages = listOf(BackupFile("hi", "Hindi", 10), BackupFile("mr", "Marathi", 10))
        val files = listOf(BackupFile("mukta", "Mukta", 1, listOf("hi", "mr")), BackupFile("b", "B", 1, listOf("hi")))
        val marathiOnly = BackupChoice(languages = FileChoice(on = true).toggle("hi", languages.map { it.key }))
        assertThat(marathiOnly.visible(files, languages).map { it.key }).containsExactly("mukta")
        val none = BackupChoice(languages = FileChoice(on = false))
        assertThat(none.visible(files, languages)).isEmpty()
    }

    @Test
    fun `croatian or serbian takes the shared dictionaries`() {
        val languages = listOf(BackupFile("hr", "Croatian", 10), BackupFile("sr", "Serbian", 10))
        val files = listOf(BackupFile("a", "A", 1, listOf("sh")), BackupFile("b", "B", 1, listOf("ru")))
        val croatianOnly = BackupChoice(languages = FileChoice(on = true).toggle("sr", languages.map { it.key }))
        assertThat(croatianOnly.chosenLanguages(languages)).containsExactly("hr", "sh")
        assertThat(croatianOnly.visible(files, languages).map { it.key }).containsExactly("a")
        val none = BackupChoice(languages = FileChoice(on = false))
        assertThat(none.visible(files, languages)).isEmpty()
    }

    @Test
    fun `slovak takes the czech dictionaries it falls back to`() {
        val languages = listOf(BackupFile("sk", "Slovak", 10), BackupFile("ja", "Japanese", 10))
        val files = listOf(BackupFile("a", "A", 1, listOf("sk")), BackupFile("b", "B", 1, listOf("cs")), BackupFile("c", "C", 1, listOf("ja")))
        val slovakOnly = BackupChoice(languages = FileChoice(on = true).toggle("ja", languages.map { it.key }))
        assertThat(slovakOnly.selectedLanguages(languages)).containsExactly("sk")
        assertThat(slovakOnly.chosenLanguages(languages)).containsExactly("sk", "cs")
        assertThat(slovakOnly.visible(files, languages).map { it.key }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun `the first choice has settings and fonts but no dictionaries`() {
        val first = BackupChoiceStore.read(mutablePreferencesOf())
        assertThat(first).isEqualTo(BackupChoice(fonts = FileChoice(on = true), dictionaries = FileChoice(on = false)))
        val stored = mutablePreferencesOf(
            stringSetPreferencesKey("backup_sections_off") to setOf("ANKI", "REMOVED_SECTION"),
            booleanPreferencesKey("backup_dictionaries_on") to true,
            stringSetPreferencesKey("backup_dictionaries_flipped") to setOf("JMdict"),
            stringSetPreferencesKey("backup_languages_flipped") to setOf("en"),
        )
        assertThat(BackupChoiceStore.read(stored)).isEqualTo(
            BackupChoice(
                off = setOf(BackupSection.ANKI),
                dictionaries = FileChoice(on = true, flipped = setOf("JMdict")),
                languages = FileChoice(on = true, flipped = setOf("en")),
            ),
        )
    }

    @Test
    fun `per-section languages round-trip through BackupChoiceStore and ignore malformed entries`() {
        val choice = BackupChoice(
            sectionLanguages = mapOf(
                BackupSection.ANKI to FileChoice(on = true, flipped = setOf("en")),
                BackupSection.AUDIO to FileChoice(on = false, flipped = setOf("ja")),
            ),
        )
        assertThat(choice.selectedLanguagesFor(BackupSection.ANKI, listOf(BackupFile("ja", "JA", null), BackupFile("en", "EN", null))))
            .containsExactly("ja")
        val toggled = choice.toggleSectionLanguage(BackupSection.ANKI, "en", listOf("ja", "en"))
        assertThat(toggled.languagesFor(BackupSection.ANKI)).isEqualTo(FileChoice(on = true))
        val malformed = mutablePreferencesOf(
            androidx.datastore.preferences.core.stringPreferencesKey("backup_section_languages") to "ANKI:1:en|UNKNOWN:0:ja|BROKEN|AUDIO:0:ja",
        )
        assertThat(BackupChoiceStore.read(malformed).sectionLanguages).isEqualTo(choice.sectionLanguages)
    }

    @Test
    fun `unchecking every visible language in a section turns that section off`() {
        val languages = listOf(BackupFile("ja", "Japanese", null), BackupFile("en", "English", null))
        val codes = languages.map { it.key }
        val oneLeft = BackupChoice().toggleSectionLanguage(BackupSection.ANKI, "en", codes, codes)
        assertThat(oneLeft.off).doesNotContain(BackupSection.ANKI)
        val noneLeft = oneLeft.toggleSectionLanguage(BackupSection.ANKI, "ja", codes, codes)
        assertThat(noneLeft.off).contains(BackupSection.ANKI)

        // Even when a section is not in off (e.g. restored from saved preferences after narrowing global languages),
        // sections() excludes it when its selectable visible languages are all unchecked.
        val narrowed = BackupChoice(
            languages = FileChoice(on = true, flipped = setOf("en")),
            sectionLanguages = mapOf(BackupSection.ANKI to FileChoice(on = false, flipped = setOf("en"))),
        )
        val selectable = narrowed.selectableSectionLanguages(BackupSection.entries, languages)
        assertThat(selectable[BackupSection.ANKI]).containsExactly("ja")
        assertThat(narrowed.sections(BackupSection.entries, emptyList(), emptyList(), selectable))
            .doesNotContain(BackupSection.ANKI)

        // Unchecking the remaining global language must not resurrect the visually unchecked section.
        val afterUncheckAll = narrowed.withGlobalLanguages(
            FileChoice(on = false),
            BackupSection.entries,
            languages,
        )
        assertThat(afterUncheckAll.off).contains(BackupSection.ANKI)

        // A narrowed format-2 archive section with no languages left in the global selection is excluded.
        val archiveSections = mapOf(BackupSection.ANKI to listOf(BackupFile("en", "English", null)))
        val jaOnly = BackupChoice(languages = FileChoice(on = true, flipped = setOf("en")))
        val archiveSelectable = jaOnly.selectableSectionLanguages(BackupSection.entries, languages, archiveSections)
        assertThat(archiveSelectable[BackupSection.ANKI]).isEmpty()
        assertThat(jaOnly.sections(BackupSection.entries, emptyList(), emptyList(), archiveSelectable))
            .doesNotContain(BackupSection.ANKI)
    }
}
