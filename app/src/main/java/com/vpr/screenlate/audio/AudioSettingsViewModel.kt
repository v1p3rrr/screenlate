package com.vpr.screenlate.audio

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.audio.AudioCandidate
import com.vpr.screenlate.core.anki.audio.AudioError
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.anki.audio.AudioSettings
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.AudioSource
import com.vpr.screenlate.core.anki.audio.AudioSourceType
import com.vpr.screenlate.core.anki.audio.OfflineAudioCollection
import com.vpr.screenlate.core.anki.audio.OfflineAudioOrdering
import com.vpr.screenlate.core.anki.audio.Pronunciation
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.AudioRegion
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.media.RecordingLimits
import com.vpr.screenlate.core.media.RecordingSettings
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.media.SentenceRecorder
import com.vpr.screenlate.core.media.SentenceRecordingState
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.registry.DictionaryKind
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.languages.ShownLanguage
import com.vpr.screenlate.overlay.SentenceRecordingControl
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What one source offers for the test word.
 *
 * @property error a short reason when the source failed; null while loading or when it answered.
 */
data class SourceTest(
    val source: AudioSource,
    val loading: Boolean = true,
    val candidates: List<AudioCandidate> = emptyList(),
    val error: AudioError? = null,
)

/** Whether the region order is used: Wiktionary is among the [sources], or the popup orders transcriptions by it. */
internal fun regionsUsed(sources: List<AudioSource>, hasTranscriptions: Boolean): Boolean =
    hasTranscriptions || sources.any { it.type == AudioSourceType.WIKTIONARY }

/** The test [word] once [language] is shown after [previous]: blank or [previous]'s sample, it becomes [language]'s. */
internal fun testWordAfter(word: String, previous: Language, language: Language): String =
    if (word.isBlank() || word == previous.support.audioTestWord) language.support.audioTestWord else word

/** A played test clip: which candidate, and whether it turned out to have no audio. */
enum class AudioCatalogCheck { IDLE, CHECKING, DONE, FAILED }

data class PlayState(val candidateId: String? = null, val sourceIndex: Int = -1, val missing: Boolean = false)

data class PendingImportConflict(
    val uri: Uri,
    val language: Language,
    val existing: OfflineAudioCollection,
)

sealed interface SentenceAudioSetupState {
    data object Ready : SentenceAudioSetupState
    data class AvailableInOtherProfile(val profileNames: List<String>) : SentenceAudioSetupState
    data object Missing : SentenceAudioSetupState
}

/** Audio settings of the language the Audio page shows: its sources, and the auto play and volume all languages share. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AudioSettingsViewModel @Inject constructor(
    private val repository: AudioSettingsRepository,
    private val finder: AudioFinder,
    private val player: AudioPlayer,
    private val lookup: DictionaryLookup,
    private val appSettings: AppSettingsRepository,
    val offlineAudio: OfflineAudioWork,
    private val overlaySettings: OverlaySettingsRepository,
    private val recordingSettings: RecordingSettingsRepository,
    private val ankiSettings: AnkiSettingsRepository,
    private val ankiNotes: AnkiNotes,
    private val naminoriSecretStore: NaminoriSecretStore,
    private val sentenceRecorder: SentenceRecorder,
    dictionaries: DictionaryRepository,
    profiles: LanguageProfiles,
    savedState: SavedStateHandle,
) : ViewModel() {
    val offlineMode: StateFlow<Boolean> =
        appSettings.offlineMode.stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedOfflineMode ?: false)

    val offlineAudioJob = offlineAudio.current.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val audioCatalogCheck = MutableStateFlow(AudioCatalogCheck.IDLE)

    fun checkAudioCatalog() {
        if (audioCatalogCheck.value == AudioCatalogCheck.CHECKING) return
        audioCatalogCheck.value = AudioCatalogCheck.CHECKING
        viewModelScope.launch {
            audioCatalogCheck.value = try {
                offlineAudio.catalog.update()
                AudioCatalogCheck.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AudioCatalogCheck.FAILED
            }
        }
    }

    fun downloadOfflineAudio(pack: CatalogAudioPack, replaces: String?) {
        viewModelScope.launch { offlineAudio.download(pack, replaces) }
    }

    fun setOfflineCollectionsOnly(enabled: Boolean) {
        testJob?.cancel()
        playJob?.cancel()
        tests.value = emptyList()
        played.value = PlayState()
        clearDialogTest()
        update { it.copy(offlineCollectionsOnly = enabled) }
    }

    val pendingImportConflict = MutableStateFlow<PendingImportConflict?>(null)
    val checkingImport = MutableStateFlow(false)
    private var importCheckJob: Job? = null

    fun importOfflineAudio(uri: Uri, language: Language, replaces: String?) {
        importCheckJob?.cancel()
        importCheckJob = viewModelScope.launch {
            checkingImport.value = true
            try {
                when (offlineAudio.checkSupportedHeader(uri)) {
                    OfflineAudioHeaderCheck.UNSUPPORTED -> {
                        offlineAudio.reportError(OfflineAudioQueueError.Kind.INVALID, language)
                        return@launch
                    }
                    OfflineAudioHeaderCheck.UNREADABLE -> {
                        offlineAudio.reportError(OfflineAudioQueueError.Kind.FILE, language)
                        return@launch
                    }
                    OfflineAudioHeaderCheck.SUPPORTED -> offlineAudio.enqueue(uri, language, replaces)
                }
            } finally {
                if (importCheckJob === coroutineContext[Job]) {
                    checkingImport.value = false
                }
            }
        }
    }

    /** Checks format header, duplicate content, or an existing usable manual pack with the same filename before enqueuing. */
    fun pickOfflineAudioToImport(uri: Uri, language: Language) {
        importCheckJob?.cancel()
        importCheckJob = viewModelScope.launch {
            checkingImport.value = true
            try {
                when (offlineAudio.checkSupportedHeader(uri)) {
                    OfflineAudioHeaderCheck.UNSUPPORTED -> {
                        offlineAudio.reportError(OfflineAudioQueueError.Kind.INVALID, language)
                        return@launch
                    }
                    OfflineAudioHeaderCheck.UNREADABLE -> {
                        offlineAudio.reportError(OfflineAudioQueueError.Kind.FILE, language)
                        return@launch
                    }
                    OfflineAudioHeaderCheck.SUPPORTED -> Unit
                }
                val meta = offlineAudio.fileMeta(uri)
                val usableManualPacks = offlineAudio.installed.value
                    .filter { it.available && it.collection.language == language && it.collection.catalogId == null }
                    .map { it.collection }
                val existing = meta.displayName?.let { name ->
                    usableManualPacks.firstOrNull { it.name.equals(name, ignoreCase = true) }
                }
                if (existing != null) {
                    val expectedSha = existing.sourceSha256
                    if (meta.size != null && existing.sourceSize == meta.size && !expectedSha.isNullOrBlank() &&
                        offlineAudio.matchesSha256(uri, expectedSha)
                    ) {
                        offlineAudio.reportError(OfflineAudioQueueError.Kind.DUPLICATE, language)
                        return@launch
                    }
                    val stillInstalled = offlineAudio.installed.value.firstOrNull {
                        it.available && it.collection.id == existing.id && it.collection.language == language
                    }?.collection
                    if (stillInstalled != null) {
                        pendingImportConflict.value = PendingImportConflict(uri, language, stillInstalled)
                    } else {
                        offlineAudio.enqueue(uri, language, replaces = null)
                    }
                } else {
                    offlineAudio.enqueue(uri, language, replaces = null)
                }
            } finally {
                if (importCheckJob === coroutineContext[Job]) {
                    checkingImport.value = false
                }
            }
        }
    }

    fun resolveImportConflict(replaceExisting: Boolean) {
        val conflict = pendingImportConflict.value ?: return
        pendingImportConflict.value = null
        importOfflineAudio(
            uri = conflict.uri,
            language = conflict.language,
            replaces = if (replaceExisting) conflict.existing.id else null,
        )
    }

    fun dismissImportConflict() {
        pendingImportConflict.value = null
    }

    fun toggleOfflineSource(index: Int) = update { audio ->
        if (index !in audio.sources.indices) return@update audio
        val target = audio.sources[index]
        if (target.type != AudioSourceType.OFFLINE_COLLECTION) return@update audio
        audio.copy(
            sources = audio.sources.mapIndexed { i, item ->
                if (i == index) item.copy(enabled = !item.enabled) else item
            },
        )
    }

    fun removeOfflineAudio(id: String) {
        importCheckJob?.cancel()
        if (pendingImportConflict.value?.existing?.id == id) {
            pendingImportConflict.value = null
        }
        val language = shown.language.value
        viewModelScope.launch {
            try {
                offlineAudio.remove(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                offlineAudio.reportError(OfflineAudioQueueError.Kind.REMOVE, language)
            }
        }
    }

    val shown = ShownLanguage(profiles, viewModelScope)

    val settings: StateFlow<AudioSettings?> = shown.language
        .flatMapLatest { repository.settings(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repository.cachedSettings(shown.language.value))

    val recordingSettingsState: StateFlow<RecordingSettings> = recordingSettings.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, recordingSettings.cachedSettings)

    val overlay: StateFlow<OverlaySettings?> = overlaySettings.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, overlaySettings.cachedSettings)

    val isRecording: StateFlow<Boolean> = sentenceRecorder.recordingState
        .map { it is SentenceRecordingState.Recording }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sentenceRecorder.isRecording)

    val sentenceAudioSetup: StateFlow<Pair<Language, SentenceAudioSetupState>?> =
        kotlinx.coroutines.flow.combine(shown.language, offlineMode, naminoriSecretStore.tokenVersion) { language, _, _ -> language }
            .flatMapLatest { language ->
                ankiSettings.languageSettings(language).map { langSettings ->
                    val active = langSettings.activeProfile
                    val activeUsesAudio = active?.usesMarker(FieldTemplate.SENTENCE_AUDIO) == true
                    val activeNaminoriBroken = activeUsesAudio &&
                        active.kind == FlashcardProfileKind.NAMINORI &&
                        ankiNotes.profileStatus(language, active) != AnkiStatus.Ready
                    val state = if (activeUsesAudio && !activeNaminoriBroken) {
                        SentenceAudioSetupState.Ready
                    } else {
                        val others = langSettings.profiles
                            .filter { it.id != active?.id && it.usesMarker(FieldTemplate.SENTENCE_AUDIO) }
                            .filter { ankiNotes.profileStatus(language, it) == AnkiStatus.Ready }
                            .map { it.displayName() }
                        when {
                            others.isNotEmpty() -> SentenceAudioSetupState.AvailableInOtherProfile(others)
                            activeUsesAudio -> SentenceAudioSetupState.Ready
                            else -> SentenceAudioSetupState.Missing
                        }
                    }
                    language to state
                }
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setRecordingEnabled(enabled: Boolean): Boolean {
        return if (enabled) {
            SentenceRecordingControl.startRecording(shown.language.value)
        } else {
            SentenceRecordingControl.stopRecording()
        }
    }

    fun setDefaultAudioEditor(enabled: Boolean) {
        viewModelScope.launch { recordingSettings.setDefaultEditor(enabled) }
    }

    fun setNormalizeAudio(enabled: Boolean) {
        viewModelScope.launch { recordingSettings.setNormalizeAudio(enabled) }
    }

    fun updateLimits(transform: (RecordingLimits) -> RecordingLimits) {
        viewModelScope.launch { recordingSettings.updateLimits(transform) }
    }

    fun setMinSilenceMillis(millis: Long) {
        viewModelScope.launch { recordingSettings.setMinSilenceMillis(millis) }
    }

    fun setSilenceMarginMillis(millis: Long) {
        viewModelScope.launch { recordingSettings.setSilenceMarginMillis(millis) }
    }

    fun setVideoAutoPause(enabled: Boolean) {
        viewModelScope.launch { overlaySettings.setVideoAutoPause(enabled) }
    }

    fun setVideoAutoResume(enabled: Boolean) {
        viewModelScope.launch { overlaySettings.setVideoAutoResume(enabled) }
    }

    /** Whether a transcription dictionary of the shown language is installed. */
    val hasTranscriptions: StateFlow<Boolean> = combine(shown.language, dictionaries.dictionaries) { language, installed ->
        installed.any { it.kind == DictionaryKind.PITCH && it.sourceLanguage == language.dictionaryCode }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val testWord = MutableStateFlow(shown.language.value.support.audioTestWord)

    /** The language [testWord] and the test results are for. */
    private var testedLanguage = shown.language.value
    val tests = MutableStateFlow<List<SourceTest>>(emptyList())
    val played = MutableStateFlow(PlayState())

    /** The result of testing the source being edited in the dialog. */
    val dialogTest = MutableStateFlow<SourceTest?>(null)

    private var testJob: Job? = null
    private var dialogJob: Job? = null
    private var playJob: Job? = null

    init {
        // Opens on the route's `language` (from the home screen), otherwise on the active one.
        Language.of(savedState.get<String>(ARG_LANGUAGE))?.let(::show)
        // The shown language also changes when the active one is changed elsewhere, as from the bubble's menu.
        viewModelScope.launch { shown.language.collect(::shownChanged) }
    }

    /** Shows [language]'s sources; the language already shown stays unpicked, so the page keeps following the active one. */
    fun show(language: Language) {
        if (language != shown.language.value) shown.show(language)
    }

    /** A test word left as the previous language's sample becomes [language]'s, and earlier test results go. */
    private fun shownChanged(language: Language) {
        val previous = testedLanguage
        if (language == previous) return
        testedLanguage = language
        testWord.value = testWordAfter(testWord.value, previous, language)
        testJob?.cancel()
        importCheckJob?.cancel()
        tests.value = emptyList()
        played.value = PlayState()
        pendingImportConflict.value = null
        clearDialogTest()
    }

    fun setAutoPlay(enabled: Boolean) = update { it.copy(autoPlay = enabled) }

    fun setVolume(volume: Int) = update { it.copy(volume = volume.coerceIn(0, 100)) }

    /** Saves the source edited in the dialog; [index] null adds it at the end. */
    fun save(index: Int?, source: AudioSource) = update { audio ->
        val sources = if (index == null) {
            audio.sources + source
        } else {
            audio.sources.mapIndexed { i, old -> if (i == index) source else old }
        }
        audio.copy(sources = sources)
    }

    fun remove(index: Int) = update { audio -> audio.copy(sources = audio.sources.filterIndexed { i, _ -> i != index }) }

    fun move(index: Int, delta: Int) = update { audio ->
        val target = index + delta
        if (target !in audio.sources.indices) return@update audio
        audio.copy(sources = audio.sources.toMutableList().apply { add(target, removeAt(index)) })
    }

    /** Moves a region of the shown language's Wiktionary recordings by [delta] places. */
    fun moveRegion(index: Int, delta: Int) {
        val language = shown.language.value
        update { audio ->
            val regions = AudioRegion.ordered(audio.regions, language.support.audioRegions).map { it.id }
            val target = index + delta
            if (target !in regions.indices) return@update audio
            audio.copy(regions = regions.toMutableList().apply { add(target, removeAt(index)) })
        }
    }

    fun resetSources() {
        val language = shown.language.value
        val packs = offlineAudio.installed.value
        update {
            it.copy(
                sources = AudioSettings.reconcileOfflineSources(
                    sources = listOf(AudioSource(AudioSourceType.OFFLINE_COLLECTION)) + AudioSettings.defaultSources(language),
                    language = language,
                    packs = packs,
                ),
                offlineSubSources = emptyList(),
            )
        }
    }

    /** Asks every configured source for the test word. */
    fun testAll() {
        val sources = settings.value?.wordSources().orEmpty()
        val language = shown.language.value
        testJob?.cancel()
        tests.value = sources.map { SourceTest(it) }
        played.value = PlayState()
        testJob = viewModelScope.launch {
            val (term, reading) = resolve(testWord.value, language)
            sources.forEachIndexed { index, source ->
                launch {
                    val result = finder.test(source, term, reading, language)
                    tests.value = tests.value.toMutableList().also { list ->
                        if (index in list.indices) {
                            list[index] = SourceTest(
                                source = source,
                                loading = false,
                                candidates = result.getOrDefault(emptyList()),
                                error = result.exceptionOrNull()?.let(AudioError::of),
                            )
                        }
                    }
                }
            }
        }
    }

    /** Tests the source being edited and plays its first clip. */
    fun testInDialog(source: AudioSource) {
        dialogJob?.cancel()
        dialogTest.value = SourceTest(source)
        val language = shown.language.value
        dialogJob = viewModelScope.launch {
            val (term, reading) = resolve(testWord.value, language)
            val result = finder.test(source, term, reading, language)
            val candidates = result.getOrDefault(emptyList())
            dialogTest.value = SourceTest(
                source,
                loading = false,
                candidates = candidates,
                error = result.exceptionOrNull()?.let(AudioError::of),
            )
            candidates.firstOrNull()?.let { play(it, -1) }
        }
    }

    /** Also drops a test still running, so its result does not show up or play after the dialog changed. */
    fun clearDialogTest() {
        dialogJob?.cancel()
        dialogTest.value = null
    }

    /** The last clip asked for plays; an earlier one still downloading is dropped. */
    fun play(candidate: AudioCandidate, sourceIndex: Int) {
        playJob?.cancel()
        val language = shown.language.value
        playJob = viewModelScope.launch {
            played.value = PlayState(candidate.id, sourceIndex)
            val (term, reading) = resolve(testWord.value, language)
            if (candidate.isSpeech) {
                if (!player.play(Pronunciation.Speech.of(term, reading, language))) {
                    played.value = PlayState(candidate.id, sourceIndex, missing = true)
                }
                return@launch
            }
            val clip = finder.download(candidate, term, reading)
            if (clip == null) played.value = PlayState(candidate.id, sourceIndex, missing = true)
            else player.play(Pronunciation.Clip(clip))
        }
    }

    /** The test word's dictionary form and reading, as a lookup in [language] finds them. */
    private suspend fun resolve(word: String, language: Language): Pair<String, String> {
        val text = word.trim().ifEmpty { language.support.audioTestWord }
        val first = runCatching { lookup.lookup(text, language, scanLength = text.length, extraEntries = false) }
            .getOrNull()?.firstOrNull()
        return first?.term?.let { it.expression to it.reading } ?: (text to "")
    }

    private fun update(transform: (AudioSettings) -> AudioSettings) {
        val language = shown.language.value
        viewModelScope.launch { repository.update(language, transform) }
    }

    companion object {
        private const val TAG = "AudioSettingsViewModel"
        /** The route argument with the code of the language the page opens on. */
        const val ARG_LANGUAGE = "language"
    }
}
