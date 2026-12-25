package com.vpr.screenlate.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.dictionary.api.imports.DictionaryImports
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val manager: BackupManager,
    private val choices: BackupChoiceStore,
    private val imports: DictionaryImports,
) : ViewModel() {
    val state: StateFlow<BackupState> = manager.state

    private val mutableFiles = MutableStateFlow<BackupFiles?>(null)

    /** The fonts and dictionaries a new backup can hold; null until read. */
    val files: StateFlow<BackupFiles?> = mutableFiles

    private val mutableCreateChoice = MutableStateFlow<BackupChoice?>(null)

    /** What the next backup holds: the last choice at first; null until read. */
    val createChoice: StateFlow<BackupChoice?> = mutableCreateChoice

    private val mutableCreateDraft = MutableStateFlow<BackupChoice?>(null)

    /** The choice being made in the dialog before a backup is created; null while the dialog is closed. */
    val createDraft: StateFlow<BackupChoice?> = mutableCreateDraft

    private val mutableRestoreChoice = MutableStateFlow(BackupChoice.ALL)

    /** What is restored; everything the backup holds at first. */
    val restoreChoice: StateFlow<BackupChoice> = mutableRestoreChoice

    private val mutableConfirmCancelImports = MutableStateFlow(false)

    /** Whether a confirmation dialog is shown to cancel active dictionary/model downloads before restoring. */
    val confirmCancelImports: StateFlow<Boolean> = mutableConfirmCancelImports

    init {
        loadFiles()
        viewModelScope.launch { mutableCreateChoice.value = choices.choice.first() }
        viewModelScope.launch {
            var loaded: Uri? = null
            manager.state.collect { state ->
                if (state is BackupState.Loaded && state.uri != loaded) mutableRestoreChoice.value = BackupChoice.ALL
                loaded = (state as? BackupState.Loaded)?.uri
                // A restore can add fonts and dictionaries.
                if (state is BackupState.Restored) loadFiles()
            }
        }
    }

    private fun loadFiles() {
        viewModelScope.launch { mutableFiles.value = manager.files() }
    }

    /** Opens the dialog with the last choice. */
    fun openCreateChoice() {
        mutableCreateDraft.value = mutableCreateChoice.value ?: return
    }

    fun changeCreateDraft(choice: BackupChoice) {
        mutableCreateDraft.value = choice
    }

    fun closeCreateChoice() {
        mutableCreateDraft.value = null
    }

    /** Keeps the dialog's choice for this and later backups and closes the dialog. */
    fun acceptCreateChoice() {
        val choice = mutableCreateDraft.value ?: return
        mutableCreateDraft.value = null
        mutableCreateChoice.value = choice
        viewModelScope.launch { choices.save(choice) }
    }

    fun changeRestoreChoice(choice: BackupChoice) {
        mutableRestoreChoice.value = choice
    }

    fun create(uri: Uri) {
        val choice = mutableCreateChoice.value ?: return
        val files = mutableFiles.value ?: return
        val fonts = choice.visible(files.fonts, files.languages).map { it.key }
        val dictionaries = choice.visible(files.dictionaries, files.languages).map { it.key }
        val sectionVisible = choice.selectableSectionLanguages(BackupSection.entries, files.languages)
        val sections = choice.sections(BackupSection.entries, fonts, dictionaries, sectionVisible)
        val sectionLanguages = BackupChoice.PER_LANGUAGE_SECTIONS
            .filter { it in sections }
            .associateWith { choice.selectedLanguagesFor(it, files.languages) }
        manager.create(
            uri,
            sections = sections,
            fontIds = choice.fonts.chosen(fonts),
            dictionaryTitles = choice.dictionaries.chosen(dictionaries),
            languages = choice.selectedLanguages(files.languages),
            sectionLanguages = sectionLanguages,
        )
    }

    fun open(uri: Uri): Boolean = manager.open(uri)

    fun restore() {
        val loaded = state.value as? BackupState.Loaded ?: return
        val choice = mutableRestoreChoice.value
        val fonts = choice.visible(loaded.fonts, loaded.languages).map { it.key }
        val dictionaries = choice.visible(loaded.dictionaryFiles, loaded.languages).map { it.key }
        val sectionVisible = choice.selectableSectionLanguages(
            loaded.sections,
            loaded.languages,
            loaded.sectionLanguages,
            loaded.manifest,
        )
        val sections = choice.sections(loaded.sections, fonts, dictionaries, sectionVisible)
        if (!affectsImports(sections, choice, loaded)) {
            startRestore(loaded, choice, fonts, dictionaries, sections, cancelImports = false)
            return
        }
        viewModelScope.launch {
            val active = imports.tasks.first().any { !it.finished }
            if (active) {
                mutableConfirmCancelImports.value = true
            } else {
                startRestore(loaded, choice, fonts, dictionaries, sections, cancelImports = false)
            }
        }
    }

    fun confirmRestoreAfterCancelImports() {
        mutableConfirmCancelImports.value = false
        val loaded = state.value as? BackupState.Loaded ?: return
        val choice = mutableRestoreChoice.value
        val fonts = choice.visible(loaded.fonts, loaded.languages).map { it.key }
        val dictionaries = choice.visible(loaded.dictionaryFiles, loaded.languages).map { it.key }
        val sectionVisible = choice.selectableSectionLanguages(
            loaded.sections,
            loaded.languages,
            loaded.sectionLanguages,
            loaded.manifest,
        )
        val sections = choice.sections(loaded.sections, fonts, dictionaries, sectionVisible)
        startRestore(loaded, choice, fonts, dictionaries, sections, cancelImports = true)
    }

    fun dismissCancelImportsDialog() {
        mutableConfirmCancelImports.value = false
    }

    private fun startRestore(
        loaded: BackupState.Loaded,
        choice: BackupChoice,
        fonts: List<String>,
        dictionaries: List<String>,
        sections: Set<BackupSection>,
        cancelImports: Boolean,
    ) {
        val sectionLanguages = BackupChoice.PER_LANGUAGE_SECTIONS
            .filter { it in sections }
            .associateWith { choice.selectedLanguagesFor(it, loaded.sectionLanguages[it] ?: loaded.languages) }
        manager.restore(
            loaded.uri,
            sections = sections,
            fontIds = choice.fonts.chosen(fonts),
            dictionaryIndices = choice.dictionaries.chosen(dictionaries).mapTo(hashSetOf()) { it.toInt() },
            languages = choice.selectedLanguages(loaded.languages),
            cancelImports = cancelImports,
            affectsImports = affectsImports(sections, choice, loaded),
            sectionLanguages = sectionLanguages,
        )
    }

    private fun affectsImports(sections: Set<BackupSection>, choice: BackupChoice, loaded: BackupState.Loaded): Boolean =
        BackupSection.DICTIONARY_FILES in sections || BackupSection.DICTIONARY_LIST in sections || choice.takesModels(loaded.languages)

    fun reset() = manager.reset()
}
