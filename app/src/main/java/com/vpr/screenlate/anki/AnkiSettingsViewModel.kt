package com.vpr.screenlate.anki

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiBackend
import com.vpr.screenlate.core.anki.AnkiCheck
import com.vpr.screenlate.core.anki.AnkiDeck
import com.vpr.screenlate.core.anki.AnkiModel
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriDeck
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.naminori.NaminoriResult
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.NoteTemplate
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.dictionary.api.registry.DictionaryRepository
import com.vpr.screenlate.dictionary.api.registry.isFor
import com.vpr.screenlate.languages.ShownLanguage
import com.vpr.screenlate.languages.ankiPronunciationColorStrings
import com.vpr.screenlate.settings.SettingsReset
import com.vpr.screenlate.settings.SettingsSection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class CrossLanguageProfile(
    val language: Language,
    val profile: FlashcardProfile,
)

sealed interface NaminoriTestUiState {
    data object Idle : NaminoriTestUiState
    data object Testing : NaminoriTestUiState
    data class Success(val accountName: String, val deckCount: Int) : NaminoriTestUiState
    data class Error(val error: NaminoriError) : NaminoriTestUiState
}

data class AnkiScreenState(
    val language: Language,
    /** Null until AnkiDroid was checked. */
    val availability: AnkiAvailability? = null,
    val decks: List<AnkiDeck> = emptyList(),
    val models: List<AnkiModel> = emptyList(),
    val fieldsByModel: Map<Long, List<String>> = emptyMap(),
    val languageSettings: LanguageFlashcardSettings = LanguageFlashcardSettings(),
    /** Active profile's checked status. */
    val status: AnkiStatus? = null,
    /** Checked status per profile ID. */
    val profileStatuses: Map<String, AnkiStatus> = emptyMap(),
    /** Markers offered for Anki templates, including Yomitan's per-dictionary markers. */
    val markers: List<String> = FieldTemplate.markersFor(language),
    /** Text-only markers offered for Naminori templates. */
    val textMarkers: List<String> = FieldTemplate.textMarkersFor(language),
    val dictionaryMarkers: List<String> = emptyList(),
    val error: String? = null,
    /** Shown from the last known state while AnkiDroid is asked again; the screen dims it and takes no taps. */
    val refreshing: Boolean = false,
) {
    val activeProfile: FlashcardProfile? get() = languageSettings.activeProfile

    fun fieldsFor(profile: FlashcardProfile?): List<String> {
        val modelId = profile?.modelId ?: return emptyList()
        return fieldsByModel[modelId] ?: profile.fields.keys.toList()
    }
}

/** The connection check in the page's AnkiDroid card. */
data class ConnectionCheck(
    /** Null until the check button was pressed. */
    val result: AnkiCheck? = null,
    /** While running, a shown result stays on the screen dimmed. */
    val running: Boolean = false,
)

/** The [shown] language's flashcard profiles and shared export settings. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnkiSettingsViewModel @Inject constructor(
    private val anki: AnkiBackend,
    private val notes: AnkiNotes,
    private val settingsRepository: AnkiSettingsRepository,
    private val settingsReset: SettingsReset,
    private val cache: AnkiConnectionCache,
    private val translationSettings: TranslationSettingsRepository,
    private val aiSettings: AiSettingsRepository,
    private val cropAreaSettings: CropAreaRepository,
    private val recordingSettings: RecordingSettingsRepository,
    private val naminoriClient: NaminoriClient,
    private val naminoriSecretStore: NaminoriSecretStore,
    private val naminoriStatusCache: NaminoriStatusCache,
    appSettings: AppSettingsRepository,
    dictionaries: DictionaryRepository,
    profiles: LanguageProfiles,
    savedState: SavedStateHandle,
) : ViewModel() {
    /** Opens on the route's `language` (e.g. from Home), otherwise the active one. */
    val shown = ShownLanguage(profiles, viewModelScope).apply {
        Language.of(savedState.get<String>(ARG_LANGUAGE))?.let(::show)
    }

    val offlineMode: StateFlow<Boolean> = appSettings.offlineMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, appSettings.cachedOfflineMode ?: false)

    val hasNaminoriToken: StateFlow<Boolean> = naminoriSecretStore.tokenVersion
        .map { naminoriSecretStore.hasToken() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val naminoriCorrupted: StateFlow<Boolean> = naminoriSecretStore.tokenVersion
        .map { naminoriSecretStore.isCorrupted() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val mutableNaminoriTest = MutableStateFlow<NaminoriTestUiState>(NaminoriTestUiState.Idle)
    val naminoriTestState: StateFlow<NaminoriTestUiState> = mutableNaminoriTest.asStateFlow()
    private val profileMutationMutex = Mutex()

    val naminoriDecks: StateFlow<List<NaminoriDeck>> = cache.naminoriDecks.asStateFlow()

    /** Whether notes get `{sentence-translation}`; the Translation page has this switch too. */
    val translationInNotes: StateFlow<Boolean?> = translationSettings.settings.map { it.ankiField }
        .stateIn(viewModelScope, SharingStarted.Eagerly, translationSettings.cachedSettings?.ankiField)

    val aiConfigured: StateFlow<Boolean> = aiSettings.settings.map { it.hasConfiguredProfile }
        .stateIn(viewModelScope, SharingStarted.Eagerly, aiSettings.cachedSettings?.hasConfiguredProfile ?: false)

    /** Whether screenshot cropping remembers the last confirmed region; synchronized with the crop editor toggle. */
    val rememberCropArea: StateFlow<Boolean?> = cropAreaSettings.settings.map { it.rememberArea }
        .stateIn(viewModelScope, SharingStarted.Eagerly, cropAreaSettings.cachedSettings?.rememberArea)

    /** Whether the audio editor opens by default when adding notes. */
    val defaultAudioEditor: StateFlow<Boolean> = recordingSettings.settings.map { it.defaultEditor }
        .stateIn(viewModelScope, SharingStarted.Eagerly, recordingSettings.cachedSettings.defaultEditor)

    fun setDefaultAudioEditor(enabled: Boolean) {
        viewModelScope.launch { recordingSettings.setDefaultEditor(enabled) }
    }

    private val connection = MutableStateFlow(opening(shown.language.value))
    private var refreshJob: Job? = null

    private val shownSettings = shown.language.flatMapLatest { language ->
        settingsRepository.languageSettings(language).map { language to it }
    }

    private val checkState = MutableStateFlow(ConnectionCheck())
    val check: StateFlow<ConnectionCheck> = checkState
    private var checkJob: Job? = null
    private var naminoriTestJob: Job? = null

    val allAnkiProfiles: StateFlow<List<CrossLanguageProfile>> = combine(
        shown.language,
        settingsRepository.allLanguageSettingsFlow(),
    ) { currentLanguage, allMap ->
        allMap.entries.flatMap { (lang, settings) ->
            settings.profiles
                .filter { it.kind == FlashcardProfileKind.ANKI && (it.modelId != null || it.fields.values.any { v -> v.isNotBlank() }) }
                .map { CrossLanguageProfile(lang, it) }
        }.sortedWith(
            compareBy<CrossLanguageProfile> { it.language != currentLanguage }
                .thenBy { it.language.name }
                .thenBy { it.profile.displayName().lowercase() },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val state: StateFlow<AnkiScreenState> = combine(
        connection,
        shownSettings,
        dictionaries.dictionaries,
        naminoriSecretStore.tokenVersion,
        offlineMode,
    ) { conn, (language, langSettings), list, _, _ ->
        val own = list.filter { it.isFor(language) }
        val glossaries = own.filter { it.termCount > 0 }.map { FieldTemplate.singleGlossaryMarker(it.title) }
        val frequencies = own.filter { it.frequencyCount > 0 }.map { FieldTemplate.singleFrequencyNumberMarker(it.title) }
        val transcriptions = own.any { it.enabled && it.pitchCount > 0 }
        conn.copy(
            language = language,
            refreshing = conn.refreshing || conn.language != language,
            languageSettings = langSettings,
            markers = FieldTemplate.markersFor(language, transcriptions),
            textMarkers = FieldTemplate.textMarkersFor(language, transcriptions),
            dictionaryMarkers = (glossaries + frequencies).distinct().sorted(),
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        connection.value.copy(
            languageSettings = settingsRepository.cachedLanguageSettings(shown.language.value) ?: LanguageFlashcardSettings(),
        ),
    )

    private fun opening(language: Language): AnkiScreenState {
        cache.last[language]?.let { return it.copy(refreshing = true) }
        val cached = settingsRepository.cachedLanguageSettings(language) ?: LanguageFlashcardSettings()
        val fieldsMap = cached.profiles
            .filter { it.kind == FlashcardProfileKind.ANKI && it.modelId != null }
            .associate { it.modelId!! to it.fields.keys.toList() }
        return AnkiScreenState(
            language = language,
            availability = AnkiAvailability.READY,
            fieldsByModel = fieldsMap,
            refreshing = true,
        )
    }

    fun show(language: Language) {
        shown.show(language)
    }

    private var skipNextResumeRefresh = true

    init {
        viewModelScope.launch {
            shown.language.collect { language ->
                connection.value = opening(language)
                refresh(language)
            }
        }
    }

    /** Re-reads AnkiDroid's decks, note types and fields when returning to the screen, skipping the initial resume already covered by [init]. */
    fun refreshOnResume() {
        if (skipNextResumeRefresh) {
            skipNextResumeRefresh = false
            return
        }
        refresh()
    }

    /** Re-reads AnkiDroid's decks, note types and fields, e.g. after the permission was granted. */
    fun refresh() = refresh(shown.language.value)

    fun checkConnection() {
        val language = shown.language.value
        load(language)
        runCheck(language)
    }

    private fun refresh(language: Language) {
        load(language)
        if (checkState.value.result != null) runCheck(language)
    }

    private fun runCheck(language: Language) {
        checkJob?.cancel()
        checkState.value = checkState.value.copy(running = true)
        checkJob = viewModelScope.launch {
            val result = runCatching { notes.check(language) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            checkState.value = ConnectionCheck(result ?: checkState.value.result)
        }
    }

    private fun load(language: Language) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val langSettings = settingsRepository.currentLanguageSettings(language)
            val availability = anki.availability()
            if (availability != AnkiAvailability.READY) {
                val statuses = langSettings.profiles.associate { it.id to notes.profileStatus(language, it) }
                val activeStatus = langSettings.activeProfile?.let { statuses[it.id] }
                answer(
                    language,
                    AnkiScreenState(
                        language = language,
                        availability = availability,
                        status = activeStatus,
                        profileStatuses = statuses,
                    ),
                )
                return@launch
            }
            runCatching {
                notes.invalidate()
                val decks = anki.decks()
                val models = anki.models()
                val modelIds = langSettings.profiles
                    .filter { it.kind == FlashcardProfileKind.ANKI }
                    .mapNotNull { it.modelId }
                    .distinct()
                val fieldsByModel = modelIds.associateWith { anki.fields(it) }
                val statuses = langSettings.profiles.associate { it.id to notes.profileStatus(language, it) }
                val activeStatus = langSettings.activeProfile?.let { statuses[it.id] }
                AnkiScreenState(
                    language = language,
                    availability = availability,
                    decks = decks,
                    models = models,
                    fieldsByModel = fieldsByModel,
                    status = activeStatus,
                    profileStatuses = statuses,
                )
            }.onSuccess { answer(language, it) }
                .onFailure {
                    if (it is CancellationException) throw it
                    answer(language, AnkiScreenState(language = language, availability = availability, error = it.message))
                }
        }
    }

    private fun answer(language: Language, state: AnkiScreenState) {
        val answer = state.copy(language = language)
        cache.last[language] = answer
        if (connection.value.language == language) connection.value = answer
    }

    fun resetSettings() {
        val language = shown.language.value
        viewModelScope.launch {
            withContext(NonCancellable) { settingsReset.reset(SettingsSection.ANKI, language) }
            if (language == Language.JAPANESE) {
                mutableNaminoriTest.value = NaminoriTestUiState.Idle
                cache.naminoriDecks.value = emptyList()
            }
            refresh()
        }
    }

    fun setTranslationInNotes(enabled: Boolean) {
        viewModelScope.launch { translationSettings.setAnkiField(enabled) }
    }

    fun setRememberCropArea(enabled: Boolean) {
        viewModelScope.launch { cropAreaSettings.setRememberArea(enabled) }
    }

    // region Profile management

    fun setActiveProfile(profileId: String) {
        val language = shown.language.value
        viewModelScope.launch {
            settingsRepository.setActiveProfile(language, profileId)
            refresh(language)
        }
    }

    fun startStarterAnkiProfile() {
        val language = shown.language.value
        viewModelScope.launch {
            settingsRepository.updateLanguageSettings(language) { current ->
                if (current.profiles.any { it.kind == FlashcardProfileKind.ANKI }) return@updateLanguageSettings current
                val created = FlashcardProfile(
                    id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
                    name = "",
                    kind = FlashcardProfileKind.ANKI,
                )
                current.copy(
                    activeProfileId = current.activeProfileId ?: created.id,
                    profiles = current.profiles + created,
                )
            }
            refresh(language)
        }
    }

    fun startStarterNaminoriProfile() {
        if (shown.language.value != Language.JAPANESE) return
        viewModelScope.launch {
            settingsRepository.updateLanguageSettings(Language.JAPANESE) { current ->
                if (current.hasNaminori()) return@updateLanguageSettings current
                val created = FlashcardProfile.newNaminori()
                current.copy(
                    activeProfileId = current.activeProfileId ?: created.id,
                    profiles = current.profiles + created,
                )
            }
            refresh(Language.JAPANESE)
        }
    }

    fun saveProfile(
        language: Language,
        profile: FlashcardProfile,
        setActiveIfFirst: Boolean = true,
        updatedSavedTemplates: Map<String, NoteTemplate>? = null,
        naminoriTokenInput: String? = null,
        preserveScreenshotDefault: Boolean = false,
    ): Boolean {
        val candidateToken = naminoriTokenInput?.trim()?.takeIf { it.isNotEmpty() }
        val validatedToken = candidateToken?.let { NaminoriSecretStore.validateToken(it) }
        if (candidateToken != null && validatedToken == null) {
            mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
            return false
        }
        viewModelScope.launch {
            withContext(NonCancellable) {
                profileMutationMutex.withLock {
                    var tokenSaved = false
                    if (validatedToken != null) {
                        tokenSaved = withContext(Dispatchers.IO) { naminoriSecretStore.setToken(validatedToken) }
                        if (tokenSaved) {
                            naminoriStatusCache.clearTokenInvalid()
                        } else {
                            mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
                        }
                    }
                    val effectiveProfile = if (tokenSaved && profile.kind == FlashcardProfileKind.NAMINORI) {
                        profile.copy(naminori = profile.naminori.copy(tokenPreviouslyConfigured = true))
                    } else {
                        profile
                    }
                    var naminoriDeckChanged = false
                    settingsRepository.updateLanguageSettings(language) { current ->
                        val existing = current.profile(effectiveProfile.id)
                        if (existing != null &&
                            effectiveProfile.kind == FlashcardProfileKind.NAMINORI &&
                            existing.naminori.deckId != effectiveProfile.naminori.deckId
                        ) {
                            naminoriDeckChanged = true
                        }
                        val others = current.profiles.filter { it.id != effectiveProfile.id }
                        val normalizedName = effectiveProfile.name.trim().ifEmpty {
                            LanguageFlashcardSettings.disambiguateName(
                                effectiveProfile.displayName(),
                                others.map { it.displayName() },
                            )
                        }
                        val screenshotDefault = if (preserveScreenshotDefault && existing != null) {
                            existing.screenshotByDefault
                        } else {
                            effectiveProfile.screenshotByDefault
                        }
                        val resolved = effectiveProfile.copy(name = normalizedName, screenshotByDefault = screenshotDefault)
                        val nextProfiles = if (existing != null) {
                            current.profiles.map { if (it.id == resolved.id) resolved else it }
                        } else {
                            current.profiles + resolved
                        }
                        val nextActive = when {
                            current.activeProfileId != null && nextProfiles.any { it.id == current.activeProfileId } -> current.activeProfileId
                            setActiveIfFirst || current.activeProfileId == null -> resolved.id
                            else -> nextProfiles.firstOrNull()?.id
                        }
                        current.copy(
                            activeProfileId = nextActive,
                            profiles = nextProfiles,
                            savedTemplates = updatedSavedTemplates ?: current.savedTemplates,
                        )
                    }
                    if (naminoriDeckChanged) naminoriStatusCache.clearDeckMissing()
                    notes.invalidate()
                }
            }
            if (language == shown.language.value) refresh(language)
        }
        return true
    }

    fun deleteProfile(profileId: String) {
        val language = shown.language.value
        val activeTest = naminoriTestJob
        naminoriTestJob = null
        activeTest?.cancel()
        viewModelScope.launch {
            withContext(NonCancellable) {
                profileMutationMutex.withLock {
                    var deletedNaminori = false
                    settingsRepository.updateLanguageSettings(language) { current ->
                        val target = current.profile(profileId)
                        if (target?.kind == FlashcardProfileKind.NAMINORI) deletedNaminori = true
                        val remaining = current.profiles.filter { it.id != profileId }
                        val nextActive = if (current.activeProfileId == profileId) {
                            remaining.firstOrNull()?.id
                        } else {
                            current.activeProfileId
                        }
                        current.copy(activeProfileId = nextActive, profiles = remaining)
                    }
                    if (deletedNaminori) {
                        withContext(Dispatchers.IO) { naminoriSecretStore.clearToken() }
                        try {
                            settingsRepository.clearLastSavedNaminoriNote()
                        } catch (_: java.io.IOException) {
                            // Shortcut cleanup is best-effort.
                        }
                        naminoriStatusCache.invalidateAll()
                        mutableNaminoriTest.value = NaminoriTestUiState.Idle
                        cache.naminoriDecks.value = emptyList()
                    }
                    notes.invalidate()
                }
            }
            if (language == shown.language.value) refresh(language)
        }
    }

    // endregion

    // region Cross-language prefill & model helpers

    suspend fun loadModelFields(modelId: Long): List<String> {
        connection.value.fieldsByModel[modelId]?.let { if (it.isNotEmpty()) return it }
        val loaded = runCatching { anki.fields(modelId) }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) {
            connection.value = connection.value.copy(
                fieldsByModel = connection.value.fieldsByModel + (modelId to loaded),
            )
        }
        return loaded
    }

    suspend fun prefillProfileFrom(
        targetLanguage: Language,
        source: CrossLanguageProfile,
        base: FlashcardProfile,
    ): FlashcardProfile {
        val src = source.profile
        val liveModels = connection.value.models.ifEmpty { runCatching { anki.models() }.getOrDefault(emptyList()) }
        val matchedModel = src.modelId?.let { id -> liveModels.firstOrNull { it.id == id } }
            ?: src.modelName?.let { name -> liveModels.firstOrNull { it.name == name } }
        val liveFields = matchedModel?.let { loadModelFields(it.id) }.orEmpty()
        val copiedFields = if (liveFields.isNotEmpty()) {
            liveFields.associateWith { src.fields[it].orEmpty() }
        } else if (matchedModel != null) {
            src.fields
        } else {
            emptyMap()
        }
        val copiedModes = if (copiedFields.isNotEmpty()) {
            src.overwriteModes.filterKeys { it in copiedFields }
        } else {
            emptyMap()
        }
        val sameLanguage = source.language == targetLanguage
        val liveDecks = if (sameLanguage) {
            connection.value.decks.ifEmpty { runCatching { anki.decks() }.getOrDefault(emptyList()) }
        } else {
            emptyList()
        }
        val matchedDeck = if (sameLanguage && src.deckId != null) {
            liveDecks.firstOrNull { it.id == src.deckId }
        } else {
            null
        }
        val allowPronunciationColors = targetLanguage.ankiPronunciationColorStrings != null
        return base.copy(
            deckId = if (sameLanguage) (matchedDeck?.id ?: src.deckId) else null,
            deckName = if (sameLanguage) (matchedDeck?.name ?: src.deckName) else null,
            modelId = matchedModel?.id,
            modelName = matchedModel?.name,
            fields = copiedFields,
            overwriteModes = copiedModes,
            tags = src.tags,
            duplicateCheck = src.duplicateCheck,
            duplicateScope = src.duplicateScope,
            duplicateScopeDeckOnly = src.duplicateScopeDeckOnly,
            duplicateAllModels = src.duplicateAllModels,
            duplicateBehavior = src.duplicateBehavior,
            screenshotByDefault = src.screenshotByDefault,
            pronunciationColorsInAnki = if (allowPronunciationColors) src.pronunciationColorsInAnki else false,
        )
    }

    fun matchingModelProfiles(
        modelId: Long?,
        modelName: String?,
        excludeProfileId: String?,
    ): List<CrossLanguageProfile> {
        if (modelId == null && modelName.isNullOrBlank()) return emptyList()
        return allAnkiProfiles.value.filter { item ->
            val p = item.profile
            p.id != excludeProfileId &&
                p.fields.values.any { it.isNotBlank() } &&
                ((modelId != null && p.modelId == modelId) || (!modelName.isNullOrBlank() && p.modelName == modelName))
        }
    }

    fun copyTemplatesFrom(
        target: FlashcardProfile,
        source: FlashcardProfile,
        liveFieldNames: List<String>,
    ): FlashcardProfile {
        val nextFields = if (liveFieldNames.isNotEmpty()) {
            liveFieldNames.associateWith { source.fields[it].orEmpty() }
        } else {
            source.fields
        }
        val nextModes = source.overwriteModes.filterKeys { it in nextFields }
        return target.copy(fields = nextFields, overwriteModes = nextModes)
    }

    // endregion

    // region Naminori actions

    fun clearNaminoriTestState() {
        mutableNaminoriTest.value = NaminoriTestUiState.Idle
    }

    fun saveNaminoriTokenIfValid(tokenInput: String): Boolean {
        val trimmed = tokenInput.trim()
        if (trimmed.isEmpty()) return false
        val validated = NaminoriSecretStore.validateToken(trimmed)
        if (validated == null) {
            mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
            return false
        }
        viewModelScope.launch {
            withContext(NonCancellable) {
                profileMutationMutex.withLock {
                    if (!settingsRepository.currentLanguageSettings(Language.JAPANESE).hasNaminori()) {
                        return@withLock
                    }
                    val saved = withContext(Dispatchers.IO) { naminoriSecretStore.setToken(validated) }
                    if (!saved) {
                        mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
                        return@withLock
                    }
                    naminoriStatusCache.clearTokenInvalid()
                    settingsRepository.updateLanguageSettings(Language.JAPANESE) { current ->
                        if (!current.hasNaminori()) return@updateLanguageSettings current
                        current.copy(
                            profiles = current.profiles.map { p ->
                                if (p.kind == FlashcardProfileKind.NAMINORI && !p.naminori.tokenPreviouslyConfigured) {
                                    p.copy(naminori = p.naminori.copy(tokenPreviouslyConfigured = true))
                                } else {
                                    p
                                }
                            },
                        )
                    }
                    notes.invalidate()
                }
            }
            if (shown.language.value == Language.JAPANESE) refresh(Language.JAPANESE)
        }
        return true
    }

    fun testAndLoadNaminori(
        tokenInput: String,
        persistOnSuccess: Boolean = true,
        onDecksLoaded: ((List<NaminoriDeck>) -> Unit)? = null,
    ) {
        naminoriTestJob?.cancel()
        naminoriTestJob = viewModelScope.launch {
            if (offlineMode.value) {
                mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Offline)
                return@launch
            }
            val trimmed = tokenInput.trim()
            val tokenOverride: String?
            if (trimmed.isNotEmpty()) {
                val validated = NaminoriSecretStore.validateToken(trimmed)
                if (validated == null) {
                    mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
                    return@launch
                }
                tokenOverride = validated
            } else {
                val hasStored = withContext(Dispatchers.IO) { naminoriSecretStore.hasToken() }
                if (!hasStored) {
                    mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.NoToken)
                    return@launch
                }
                tokenOverride = null
            }

            mutableNaminoriTest.value = NaminoriTestUiState.Testing
            val meResult = naminoriClient.getMe(tokenOverride = tokenOverride)
            if (meResult is NaminoriResult.Failure) {
                if (tokenOverride == null && meResult.error == NaminoriError.Unauthorized) {
                    naminoriStatusCache.markTokenInvalid()
                }
                mutableNaminoriTest.value = NaminoriTestUiState.Error(meResult.error)
                return@launch
            }
            val decksResult = naminoriClient.getDecks(tokenOverride = tokenOverride)
            if (decksResult is NaminoriResult.Failure) {
                if (tokenOverride == null && decksResult.error == NaminoriError.Unauthorized) {
                    naminoriStatusCache.markTokenInvalid()
                }
                mutableNaminoriTest.value = NaminoriTestUiState.Error(decksResult.error)
                return@launch
            }

            val account = (meResult as NaminoriResult.Success).value
            val decks = (decksResult as NaminoriResult.Success).value
            if (persistOnSuccess) {
                var aborted = false
                withContext(NonCancellable) {
                    profileMutationMutex.withLock {
                        val hasNaminori = settingsRepository.currentLanguageSettings(Language.JAPANESE).hasNaminori()
                        if (!hasNaminori) {
                            aborted = true
                            return@withLock
                        }
                        if (tokenOverride != null) {
                            val saved = withContext(Dispatchers.IO) { naminoriSecretStore.setToken(tokenOverride) }
                            if (!saved) {
                                mutableNaminoriTest.value = NaminoriTestUiState.Error(NaminoriError.Unauthorized)
                                aborted = true
                                return@withLock
                            }
                        }
                        naminoriStatusCache.clearTokenInvalid()
                        naminoriStatusCache.clearDeckMissing()
                        settingsRepository.updateLanguageSettings(Language.JAPANESE) { current ->
                            if (!current.hasNaminori()) return@updateLanguageSettings current
                            current.copy(
                                profiles = current.profiles.map { p ->
                                    if (p.kind == FlashcardProfileKind.NAMINORI && !p.naminori.tokenPreviouslyConfigured) {
                                        p.copy(naminori = p.naminori.copy(tokenPreviouslyConfigured = true))
                                    } else {
                                        p
                                    }
                                },
                            )
                        }
                        notes.invalidate()
                        cache.naminoriDecks.value = decks
                        mutableNaminoriTest.value = NaminoriTestUiState.Success(account.name, decks.size)
                    }
                }
                if (aborted) return@launch
                onDecksLoaded?.invoke(decks)
                refresh(shown.language.value)
            } else {
                cache.naminoriDecks.value = decks
                mutableNaminoriTest.value = NaminoriTestUiState.Success(account.name, decks.size)
                onDecksLoaded?.invoke(decks)
            }
        }
    }

    // endregion

    // region Inline single-profile mutators (save immediately to DataStore)

    private fun updateInlineAnkiProfile(
        profileId: String?,
        refreshAfter: Boolean = false,
        transform: (FlashcardProfile, LanguageFlashcardSettings) -> FlashcardProfile,
    ) {
        val language = shown.language.value
        viewModelScope.launch {
            var naminoriDeckChanged = false
            var statusInputsChanged = refreshAfter
            settingsRepository.updateLanguageSettings(language) { current ->
                val existing = profileId?.let { current.profile(it) } ?: current.activeProfile
                val base = existing ?: FlashcardProfile(
                    id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
                    name = "",
                    kind = FlashcardProfileKind.ANKI,
                )
                val updated = transform(base, current)
                if (updated.kind == FlashcardProfileKind.NAMINORI && updated.naminori.deckId != base.naminori.deckId) {
                    naminoriDeckChanged = true
                }
                if (updated.configured != base.configured) {
                    statusInputsChanged = true
                }
                val firstField = updated.modelId?.let { connection.value.fieldsByModel[it]?.firstOrNull() }
                if (firstField != null && updated.fields[firstField].isNullOrBlank() != base.fields[firstField].isNullOrBlank()) {
                    statusInputsChanged = true
                }
                val nextProfiles = if (existing != null) {
                    current.profiles.map { if (it.id == existing.id) updated else it }
                } else {
                    current.profiles + updated
                }
                current.copy(
                    activeProfileId = current.activeProfileId ?: updated.id,
                    profiles = nextProfiles,
                )
            }
            if (naminoriDeckChanged) {
                naminoriStatusCache.clearDeckMissing()
                notes.invalidate()
                if (language == shown.language.value) refresh(language)
            } else if (statusInputsChanged && language == shown.language.value) {
                refresh(language)
            }
        }
    }

    fun selectInlineDeck(profileId: String?, deck: AnkiDeck) {
        updateInlineAnkiProfile(profileId, refreshAfter = true) { p, _ -> p.copy(deckId = deck.id, deckName = deck.name) }
    }

    fun clearInlineDeck(profileId: String?) {
        updateInlineAnkiProfile(profileId, refreshAfter = true) { p, _ -> p.copy(deckId = null, deckName = null) }
    }

    fun selectInlineModel(profileId: String?, model: AnkiModel) {
        val language = shown.language.value
        viewModelScope.launch {
            val fields = anki.fields(model.id)
            if (fields.isEmpty()) {
                refresh(language)
                return@launch
            }
            settingsRepository.updateLanguageSettings(language) { current ->
                val existing = profileId?.let { current.profile(it) } ?: current.activeProfile
                val base = existing ?: FlashcardProfile(
                    id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
                    name = "",
                    kind = FlashcardProfileKind.ANKI,
                )
                val saved = base.modelName
                    ?.let { current.savedTemplates + (it to NoteTemplate(base.fields, base.overwriteModes)) }
                    ?: current.savedTemplates
                val restored = saved[model.name]
                val suggested = FieldTemplate.guess(model.name, fields, language)
                val updated = base.copy(
                    modelId = model.id,
                    modelName = model.name,
                    fields = fields.associateWith { restored?.fields?.get(it) ?: suggested[it].orEmpty() },
                    overwriteModes = restored?.overwriteModes.orEmpty(),
                )
                val nextProfiles = if (existing != null) {
                    current.profiles.map { if (it.id == existing.id) updated else it }
                } else {
                    current.profiles + updated
                }
                current.copy(
                    activeProfileId = current.activeProfileId ?: updated.id,
                    profiles = nextProfiles,
                    savedTemplates = saved - model.name,
                )
            }
            connection.value = connection.value.copy(
                fieldsByModel = connection.value.fieldsByModel + (model.id to fields),
            )
            refresh(language)
        }
    }

    fun clearInlineModel(profileId: String?) {
        val language = shown.language.value
        viewModelScope.launch {
            settingsRepository.updateLanguageSettings(language) { current ->
                val existing = profileId?.let { current.profile(it) } ?: current.activeProfile ?: return@updateLanguageSettings current
                val saved = existing.modelName
                    ?.let { current.savedTemplates + (it to NoteTemplate(existing.fields, existing.overwriteModes)) }
                    ?: current.savedTemplates
                val updated = existing.copy(
                    modelId = null,
                    modelName = null,
                    fields = emptyMap(),
                    overwriteModes = emptyMap(),
                )
                current.copy(
                    profiles = current.profiles.map { if (it.id == existing.id) updated else it },
                    savedTemplates = saved,
                )
            }
            refresh(language)
        }
    }

    fun updateInlineFieldList(profileId: String?) {
        val language = shown.language.value
        viewModelScope.launch {
            val current = settingsRepository.currentLanguageSettings(language)
            val profile = profileId?.let { current.profile(it) } ?: current.activeProfile ?: return@launch
            val modelId = profile.modelId ?: return@launch
            val fields = anki.fields(modelId)
            if (fields.isEmpty()) return@launch
            val suggested = FieldTemplate.guess(profile.modelName.orEmpty(), fields, language)
            settingsRepository.updateLanguageSettings(language) { langSettings ->
                langSettings.copy(
                    profiles = langSettings.profiles.map { p ->
                        if (p.id == profile.id) {
                            p.copy(
                                fields = fields.associateWith { p.fields[it] ?: suggested[it].orEmpty() },
                                overwriteModes = p.overwriteModes.filterKeys { it in fields },
                            )
                        } else {
                            p
                        }
                    },
                )
            }
            refresh(language)
        }
    }

    fun applyInlinePrefill(profileId: String?, source: CrossLanguageProfile) {
        val language = shown.language.value
        viewModelScope.launch {
            val current = settingsRepository.currentLanguageSettings(language)
            val base = profileId?.let { current.profile(it) } ?: current.activeProfile ?: FlashcardProfile(
                id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID,
                name = "",
                kind = FlashcardProfileKind.ANKI,
            )
            val prefilled = prefillProfileFrom(language, source, base)
            settingsRepository.updateLanguageSettings(language) { langSettings ->
                val exists = langSettings.profiles.any { it.id == prefilled.id }
                val nextProfiles = if (exists) {
                    langSettings.profiles.map { if (it.id == prefilled.id) prefilled else it }
                } else {
                    langSettings.profiles + prefilled
                }
                langSettings.copy(
                    activeProfileId = langSettings.activeProfileId ?: prefilled.id,
                    profiles = nextProfiles,
                )
            }
            refresh(language)
        }
    }

    fun applyInlineCopyTemplates(profileId: String?, source: FlashcardProfile) {
        val language = shown.language.value
        viewModelScope.launch {
            val current = settingsRepository.currentLanguageSettings(language)
            val profile = profileId?.let { current.profile(it) } ?: current.activeProfile ?: return@launch
            val liveFields = profile.modelId?.let { loadModelFields(it) }.orEmpty()
            val updated = copyTemplatesFrom(profile, source, liveFields)
            settingsRepository.updateLanguageSettings(language) { langSettings ->
                langSettings.copy(profiles = langSettings.profiles.map { if (it.id == updated.id) updated else it })
            }
            refresh(language)
        }
    }

    fun updateInlineProfile(profileId: String?, transform: (FlashcardProfile) -> FlashcardProfile) {
        updateInlineAnkiProfile(profileId) { p, _ -> transform(p) }
    }

    // endregion

    companion object {
        const val ARG_LANGUAGE = "language"
    }
}
