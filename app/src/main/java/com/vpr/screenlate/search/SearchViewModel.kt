package com.vpr.screenlate.search

import android.content.res.Resources
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.common.settings.ThemeMode
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.NoTermDictionary
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.DictionaryTagNotes
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.overlay.fonts.PageAppearance
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.overlay.install.InstallationStatus
import com.vpr.screenlate.overlay.install.LanguageInstallation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Results for one search text. [kanji] is the first character's kanji entry when no word was found; [noTermDictionary]
 * is set when nothing was found because no dictionary with definitions is searched.
 */
data class SearchResults(
    val text: String,
    val language: Language,
    val results: List<LookupResult>,
    val noTermDictionary: NoTermDictionary?,
    val kanji: KanjiResult? = null,
    val installation: InstallationStatus? = null,
)

@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val lookup: DictionaryLookup,
    val ankiDroid: AnkiDroid,
    val notes: AnkiNotes,
    val audio: AudioFinder,
    val audioSettings: AudioSettingsRepository,
    val audioPlayer: AudioPlayer,
    val translation: SentenceTranslation,
    appSettings: AppSettingsRepository,
    private val ankiSettings: AnkiSettingsRepository,
    private val pageAppearance: PageAppearance,
    profiles: LanguageProfiles,
    private val installation: LanguageInstallation,
) : ViewModel() {
    private val overrideLanguage = MutableStateFlow<Language?>(null)

    val profilesState: StateFlow<LanguageProfilesState> = profiles.state
        .stateIn(viewModelScope, SharingStarted.Eagerly, profiles.cachedState ?: LanguageProfilesState.DEFAULT)

    val language: StateFlow<Language> = combine(profilesState, overrideLanguage, ::searchLanguage)
        .stateIn(viewModelScope, SharingStarted.Eagerly, profilesState.value.active)

    fun selectLanguage(language: Language) {
        val state = profilesState.value
        if (language in state.turnedOn) overrideLanguage.value = language.takeUnless { it == state.active }
    }

    val flashcardSettings: StateFlow<LanguageFlashcardSettings> = language
        .flatMapLatest { ankiSettings.languageSettings(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ankiSettings.cachedLanguageSettings(profilesState.value.active) ?: LanguageFlashcardSettings(),
        )

    fun selectFlashcardProfile(profileId: String) {
        val current = language.value
        viewModelScope.launch { ankiSettings.setActiveProfile(current, profileId) }
    }

    /** Fonts and custom CSS of the result page. */
    val appearance: Flow<JsonObject> = language.flatMapLatest { pageAppearance.json(it) }

    val query = MutableStateFlow("")

    val themeMode: StateFlow<ThemeMode> =
        appSettings.themeMode.stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedThemeMode ?: ThemeMode.SYSTEM)

    val offlineMode: StateFlow<Boolean> =
        appSettings.offlineMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), appSettings.cachedOfflineMode ?: false)

    val isOffline: () -> Boolean = appSettings::blocksRemoteAccess

    val dictionaryInputs = language.flatMapLatest { selected ->
        lookup.dictionaryInputs(selected).map { selected to it }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)

    val results: StateFlow<SearchResults?> = searchRequests(
        query.debounce(SEARCH_DELAY_MS),
        language.flatMapLatest { installation.observe(it) },
        dictionaryInputs.filterNotNull().map { it.first },
    ).mapLatest { request ->
        request?.let { (text, language, status) ->
            if (text.isBlank()) null else search(text, language, status = status)
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val dictionaryLookup: DictionaryLookup get() = lookup

    suspend fun search(
        text: String,
        language: Language = this.language.value,
        primaryReading: String? = null,
        status: InstallationStatus? = null,
    ): SearchResults = withContext(Dispatchers.Default) {
        val trimmed = text.trim()
        val readiness = status ?: installation.current(language)
        if (!readiness.dictionaryReady) return@withContext SearchResults(trimmed, language, emptyList(), noTermDictionary = null, installation = readiness)
        val found = orElse(emptyList()) { lookup.lookupQuery(trimmed, language, primaryReading = primaryReading) }
        if (found.isNotEmpty()) return@withContext SearchResults(trimmed, language, found, noTermDictionary = null)
        val kanji = orElse(null) { lookup.characterEntry(trimmed, language) }
        val noTermDictionary = orElse(null) { lookup.noTermDictionary(language) }
        SearchResults(trimmed, language, found, noTermDictionary = noTermDictionary, kanji = kanji)
    }

    suspend fun kanji(character: String): KanjiResult =
        orElse(KanjiResult(character)) { lookup.kanji(character, language.value) }

    suspend fun styles(language: Language): List<DictionaryStyle> = orElse(emptyList()) { lookup.styles(language) }

    suspend fun tagNotes(resources: Resources): List<DictionaryTagNotes> = orElse(emptyList()) { lookup.tagNotes(resources) }

    fun setDictionaryCollapsed(dictionary: String, collapsed: Boolean) {
        viewModelScope.launch { pageAppearance.setDictionaryCollapsed(dictionary, collapsed) }
    }

    /** [fallback] when [block] fails; a cancellation is passed on, so a replaced search does not show as empty. */
    private inline fun <T> orElse(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fallback
    }

    companion object {
        const val SEARCH_DELAY_MS = 150L
        const val SEARCH_INPUT_BATCH_MS = 16L
    }
}

internal data class SearchRequest(
    val query: String,
    val language: Language,
    val status: InstallationStatus,
)

/**
 * Each dictionary input emission can change a ready query, even when readiness itself stays equal.
 * Simultaneous readiness and dictionary-input updates are batched over [batchDelayMs] without delaying typing.
 */
@OptIn(FlowPreview::class)
internal fun searchRequests(
    query: Flow<String>,
    readiness: Flow<InstallationStatus>,
    dictionaryInputs: Flow<Language>,
    batchDelayMs: Long = SearchViewModel.SEARCH_INPUT_BATCH_MS,
): Flow<SearchRequest?> {
    val combinedInputs = combine(
        readiness.distinctUntilChanged(::sameSearchReadiness),
        dictionaryInputs,
    ) { status, language ->
        if (status.language == language) language to status else null
    }
    val batchedInputs = if (batchDelayMs > 0L) combinedInputs.debounce(batchDelayMs) else combinedInputs
    return combine(query, batchedInputs) { text, ready ->
        ready?.let { (language, status) -> SearchRequest(text, language, status) }
    }
}

internal fun searchLanguage(state: LanguageProfilesState, override: Language?): Language =
    override?.takeIf { it in state.turnedOn } ?: state.active

/**
 * Ignores download-progress percent ticks so Search neither re-runs lookups while ready nor re-renders the static
 * missing-dictionary prompt. Still fires when readiness flips, failure/running state changes while unready, or an
 * unfinished task finishes (its id leaves [InstallationStatus.tasks]) so newly installed dictionaries appear.
 */
internal fun sameSearchReadiness(old: InstallationStatus, new: InstallationStatus): Boolean {
    if (old.language != new.language || old.dictionaryReady != new.dictionaryReady) return false
    return if (old.dictionaryReady) {
        old.tasks.size == new.tasks.size && old.tasks.indices.all { i -> old.tasks[i].id == new.tasks[i].id }
    } else {
        (old.failures > 0) == (new.failures > 0) && old.tasks.isNotEmpty() == new.tasks.isNotEmpty()
    }
}
