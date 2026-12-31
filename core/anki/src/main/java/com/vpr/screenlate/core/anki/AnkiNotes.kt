package com.vpr.screenlate.core.anki

import android.content.Context
import com.vpr.screenlate.core.anki.audio.AudioClip
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.naminori.NaminoriImageCompressor
import com.vpr.screenlate.core.anki.naminori.NaminoriMediaPrep
import com.vpr.screenlate.core.anki.naminori.NaminoriMineRequest
import com.vpr.screenlate.core.anki.naminori.NaminoriResult
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.naminori.NaminoriTextFormatter
import com.vpr.screenlate.core.anki.naminori.NaminoriWordQuery
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.defaultNaminoriTempDir
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettings
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.settings.LanguageFlashcardSettings
import com.vpr.screenlate.core.anki.settings.LastSavedNote
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface SentenceAudioAttachment {
    /** Sentence audio was not requested for this note. */
    data object None : SentenceAudioAttachment

    /** Sentence audio was requested and successfully prepared in [file]. */
    data class Attached(val file: File) : SentenceAudioAttachment

    /** Sentence audio was intentionally omitted by the user or skipped by duplicate keep policy. */
    data object Omitted : SentenceAudioAttachment

    /** Sentence audio was requested but export or media preparation failed. */
    data class Failed(val cause: Throwable? = null) : SentenceAudioAttachment
}

/**
 * Everything needed to fill one note. [values] holds the text markers; media markers (`{screenshot}`,
 * `{audio}`) are filled from the files after they are copied into AnkiDroid or uploaded to Naminori.
 */
data class NoteRequest(
    val values: Map<String, String>,
    val screenshot: File? = null,
    val audio: AudioClip? = null,
    val sentenceAudio: SentenceAudioAttachment = SentenceAudioAttachment.None,
    val alternatePronunciation: Map<String, String> = emptyMap(),
    val matchedText: String? = null,
    val hasDeinflectionTrace: Boolean = false,
)

sealed interface AddResult {
    data class Added(val noteId: Long) : AddResult

    data class Updated(val noteId: Long) : AddResult

    data class AddedNaminori(
        val cardId: String,
        val deckId: String? = null,
        val deckName: String? = null,
        val addedAsExample: Boolean = false,
        val silentAudioDropped: Boolean = false,
        val tagsFailed: Boolean = false,
    ) : AddResult

    /** Blocked by the duplicate check with [DuplicateBehavior.PREVENT]; [noteIds] are the existing notes. */
    data class Duplicate(val noteIds: List<Long>) : AddResult

    /** An incomplete duplicate check prevented the note from being written. */
    data object DuplicateCheckFailed : AddResult

    data object ConfigurationChanged : AddResult

    data object NotConfigured : AddResult

    data object WriteInProgress : AddResult

    data object Unconfirmed : AddResult

    data class Unavailable(val availability: AnkiAvailability) : AddResult

    data class NaminoriFailed(val error: NaminoriError) : AddResult

    /** AnkiDroid answered but did not store the note. */
    data object Rejected : AddResult

    data class Failed(val message: String) : AddResult
}

/** Stops waiting for a provider reply without cancelling or repeating the submitted mutation. */
data class NoteWriteDeadline(val timeoutMillis: Long, val onLateResult: (AddResult) -> Unit = {})

/** Effective destination and write policy captured before preparing a note's attachments. */
class NoteTarget internal constructor(
    val language: Language,
    internal val profile: FlashcardProfile,
    internal val tokenVersion: Long = 0L,
    internal val wasOffline: Boolean = false,
) {
    val kind: FlashcardProfileKind get() = profile.kind
    val profileId: String get() = profile.id
    val markers: Set<String> = profile.usedMarkers()
    val pronunciationColorsInAnki: Boolean get() = profile.pronunciationColorsInAnki
    val hasScreenshot: Boolean get() = "screenshot" in markers
    val hasSentenceAudio: Boolean get() = FieldTemplate.SENTENCE_AUDIO in markers
    internal val settings: AnkiSettings get() = profile.toLegacyAnkiSettings()
}

/** Something that broke in a flashcard setup without the user changing Screenlate's settings. */
enum class AnkiProblem {
    NOT_INSTALLED,
    NO_PERMISSION,
    MODEL_MISSING,
    DECK_MISSING,
    FIELDS_CHANGED,
    NAMINORI_NO_TOKEN,
    NAMINORI_TOKEN_INVALID,
    NAMINORI_OFFLINE,
    NAMINORI_DECK_MISSING,
    NAMINORI_KEYSTORE_CORRUPTED,
}

sealed interface AnkiStatus {
    data object Ready : AnkiStatus

    /** Flashcard export was never set up; nothing to warn about. */
    data object NotConfigured : AnkiStatus

    /** AnkiDroid did not answer transiently; retryable, not a broken configuration. */
    data object NoAnswer : AnkiStatus

    data class Broken(val problem: AnkiProblem) : AnkiStatus
}

data class ProfileProblem(
    val language: Language,
    val profileId: String,
    val profileName: String,
    val kind: FlashcardProfileKind,
    val problem: AnkiProblem,
)

sealed interface SentenceAudioStartStatus {
    data object Ready : SentenceAudioStartStatus
    data class AvailableInOtherProfile(val profileNames: List<String>) : SentenceAudioStartStatus
    data class Broken(val problem: AnkiProblem) : SentenceAudioStartStatus
    data object NotConfigured : SentenceAudioStartStatus
    data object NoAnswer : SentenceAudioStartStatus
}

/** Builds notes from field templates and adds them to the active profile target (AnkiDroid or Naminori). */
@Singleton
class AnkiNotes internal constructor(
    private val anki: AnkiBackend,
    private val settingsRepository: AnkiSettingsRepository,
    private val naminoriClient: NaminoriClient?,
    private val naminoriSecrets: NaminoriSecretStore,
    private val naminoriStatusCache: NaminoriStatusCache,
    private val isOffline: () -> Boolean,
    private val offlineFlow: Flow<Boolean>,
    private val imageCompressor: NaminoriImageCompressor,
    private val tempDirProvider: () -> File,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        anki: AnkiBackend,
        settingsRepository: AnkiSettingsRepository,
        naminoriClient: NaminoriClient,
        naminoriSecrets: NaminoriSecretStore,
        naminoriStatusCache: NaminoriStatusCache,
        appSettings: AppSettingsRepository,
    ) : this(
        anki = anki,
        settingsRepository = settingsRepository,
        naminoriClient = naminoriClient,
        naminoriSecrets = naminoriSecrets,
        naminoriStatusCache = naminoriStatusCache,
        isOffline = appSettings::blocksRemoteAccess,
        offlineFlow = appSettings.offlineMode,
        imageCompressor = NaminoriImageCompressor.DEFAULT,
        tempDirProvider = { defaultNaminoriTempDir(context) },
    )

    constructor(
        anki: AnkiBackend,
        settingsRepository: AnkiSettingsRepository,
    ) : this(
        anki = anki,
        settingsRepository = settingsRepository,
        naminoriClient = null,
        naminoriSecrets = InMemoryNaminoriSecretStore(),
        naminoriStatusCache = NaminoriStatusCache(),
        isOffline = { false },
        offlineFlow = emptyFlow(),
        imageCompressor = NaminoriImageCompressor.DEFAULT,
        tempDirProvider = { File(System.getProperty("java.io.tmpdir"), "screenlate-naminori") },
    )

    private val fieldCache = mutableMapOf<Long, List<String>>()
    private val writeLock = Mutex()
    val isWriting: Boolean get() = writeLock.isLocked

    suspend fun settings(language: Language): AnkiSettings = settingsRepository.current(language)

    suspend fun languageSettings(language: Language): LanguageFlashcardSettings =
        settingsRepository.currentLanguageSettings(language)

    fun languageSettingsFlow(language: Language): Flow<LanguageFlashcardSettings> =
        settingsRepository.languageSettings(language)

    val naminoriTokenVersion: StateFlow<Long> get() = naminoriSecrets.tokenVersion

    val naminoriTokenInvalid: Boolean get() = naminoriStatusCache.tokenInvalid

    val naminoriDeckMissing: Boolean get() = naminoriStatusCache.deckMissing

    suspend fun hasUsableNaminoriToken(): Boolean = withContext(Dispatchers.IO) {
        !naminoriSecrets.isCorrupted() && naminoriSecrets.hasToken()
    }

    fun cachedLanguageSettings(language: Language): LanguageFlashcardSettings? =
        settingsRepository.cachedLanguageSettings(language)

    suspend fun setActiveProfile(language: Language, profileId: String) =
        settingsRepository.setActiveProfile(language, profileId)

    suspend fun activeProfile(language: Language): FlashcardProfile? =
        languageSettings(language).activeProfile

    fun cachedActiveProfile(language: Language): FlashcardProfile? =
        settingsRepository.cachedLanguageSettings(language)?.activeProfile

    fun cachedLastSavedNote(): LastSavedNote? = settingsRepository.cachedLastSavedNote()

    suspend fun lastSavedNote(): LastSavedNote? = settingsRepository.lastSavedNote()

    suspend fun forgetSavedNote(note: LastSavedNote) = settingsRepository.forgetSavedNote(note)

    fun cachedLastSavedNoteId(): Long? = settingsRepository.cachedLastSavedNoteId()

    suspend fun lastSavedNoteId(): Long? = settingsRepository.lastSavedNoteId()

    suspend fun forgetSavedNote(id: Long) = settingsRepository.forgetSavedNote(id)

    suspend fun setScreenshotByDefault(target: NoteTarget, enabled: Boolean): Boolean {
        var saved = false
        settingsRepository.updateLanguageSettings(target.language) { langSettings ->
            val active = langSettings.activeProfile ?: return@updateLanguageSettings langSettings
            if (active.effectiveForTarget() != target.profile) return@updateLanguageSettings langSettings
            saved = true
            langSettings.copy(
                profiles = langSettings.profiles.map {
                    if (it.id == active.id) it.copy(screenshotByDefault = enabled) else it
                },
            )
        }
        return saved
    }

    private fun effectiveProfileOrPlaceholder(profile: FlashcardProfile?): FlashcardProfile =
        (profile ?: FlashcardProfile(id = LanguageFlashcardSettings.DEFAULT_PROFILE_ID, name = "")).effectiveForTarget()

    suspend fun freezeTarget(language: Language): NoteTarget {
        val profile = effectiveProfileOrPlaceholder(activeProfile(language))
        return NoteTarget(
            language = language,
            profile = profile,
            tokenVersion = naminoriSecrets.tokenVersion.value,
            wasOffline = isOffline(),
        )
    }

    /** Captures the same destination and fields used to configure an open lookup page. */
    fun freezeTarget(language: Language, profile: FlashcardProfile, offline: Boolean): NoteTarget =
        NoteTarget(language, profile.effectiveForTarget(), naminoriSecrets.tokenVersion.value, offline)

    fun cachedTarget(language: Language): NoteTarget? =
        settingsRepository.cachedLanguageSettings(language)?.activeProfile?.let { profile ->
            NoteTarget(
                language = language,
                profile = profile.effectiveForTarget(),
                tokenVersion = naminoriSecrets.tokenVersion.value,
                wasOffline = isOffline(),
            )
        }

    /** Checks the stored setup for menus that cannot wait for the AnkiDroid provider; null until the first read. */
    fun cachedUsesMarker(language: Language, marker: String): Boolean? =
        settingsRepository.cachedLanguageSettings(language)?.usesMarker(marker)

    fun targetChanged(target: NoteTarget): Flow<Boolean> {
        val settingsChanged = combine(
            settingsRepository.languageSettings(target.language),
            naminoriSecrets.tokenVersion,
        ) { langSettings, tokenVer ->
            val active = effectiveProfileOrPlaceholder(langSettings.activeProfile)
            active != target.profile ||
                (target.kind == FlashcardProfileKind.NAMINORI && tokenVer != target.tokenVersion)
        }
        return combine(settingsChanged, offlineFlow.map { it }.let { flow ->
            kotlinx.coroutines.flow.flow {
                emit(isOffline())
                flow.collect { emit(it) }
            }
        }) { changed, offline ->
            changed || (target.kind == FlashcardProfileKind.NAMINORI && offline && !target.wasOffline)
        }
    }

    /** Checks whether the captured configuration can still be used to prepare a note. */
    suspend fun isCurrent(target: NoteTarget): Boolean {
        val active = effectiveProfileOrPlaceholder(activeProfile(target.language))
        if (active != target.profile) return false
        if (target.kind == FlashcardProfileKind.NAMINORI) {
            if (naminoriSecrets.tokenVersion.value != target.tokenVersion) return false
            if (isOffline() && !target.wasOffline) return false
        }
        return true
    }

    /** Whether notes can be added now with the active profile of [language]. */
    suspend fun ready(language: Language): Boolean {
        val profile = activeProfile(language) ?: return false
        return when (profile.kind) {
            FlashcardProfileKind.ANKI -> {
                val modelId = profile.modelId ?: return false
                profile.configured && anki.availability() == AnkiAvailability.READY && fieldNames(modelId).isNotEmpty()
            }
            FlashcardProfileKind.NAMINORI -> profileStatus(language, profile) == AnkiStatus.Ready
        }
    }

    /** Checks the active profile of [language]. */
    suspend fun status(language: Language): AnkiStatus {
        val profile = activeProfile(language) ?: return AnkiStatus.NotConfigured
        return profileStatus(language, profile)
    }

    suspend fun profileStatus(language: Language, profile: FlashcardProfile): AnkiStatus {
        if (profile.kind == FlashcardProfileKind.NAMINORI) {
            if (language != Language.JAPANESE) return AnkiStatus.NotConfigured
            val (corrupted, hasToken, offline) = withContext(Dispatchers.IO) {
                Triple(naminoriSecrets.isCorrupted(), naminoriSecrets.hasToken(), isOffline())
            }
            if (corrupted) return AnkiStatus.Broken(AnkiProblem.NAMINORI_KEYSTORE_CORRUPTED)
            if (!hasToken) {
                return if (profile.naminori.tokenPreviouslyConfigured) {
                    AnkiStatus.Broken(AnkiProblem.NAMINORI_NO_TOKEN)
                } else {
                    AnkiStatus.NotConfigured
                }
            }
            if (!profile.configured) return AnkiStatus.NotConfigured
            if (offline) return AnkiStatus.Broken(AnkiProblem.NAMINORI_OFFLINE)
            if (naminoriStatusCache.tokenInvalid) return AnkiStatus.Broken(AnkiProblem.NAMINORI_TOKEN_INVALID)
            if (naminoriStatusCache.deckMissing) return AnkiStatus.Broken(AnkiProblem.NAMINORI_DECK_MISSING)
            return AnkiStatus.Ready
        }
        val modelId = profile.modelId
        if (!profile.configured || modelId == null) return AnkiStatus.NotConfigured
        when (anki.availability()) {
            AnkiAvailability.NOT_INSTALLED -> return AnkiStatus.Broken(AnkiProblem.NOT_INSTALLED)
            AnkiAvailability.NO_PERMISSION -> return AnkiStatus.Broken(AnkiProblem.NO_PERMISSION)
            AnkiAvailability.READY -> Unit
        }
        val fields = anki.fields(modelId)
        synchronized(fieldCache) { if (fields.isEmpty()) fieldCache.remove(modelId) else fieldCache[modelId] = fields }
        if (fields.isEmpty()) {
            return if (anki.models().isEmpty()) AnkiStatus.NoAnswer else AnkiStatus.Broken(AnkiProblem.MODEL_MISSING)
        }
        val decks = anki.decks()
        if (decks.isEmpty()) return AnkiStatus.NoAnswer
        if (decks.none { it.id == profile.deckId }) return AnkiStatus.Broken(AnkiProblem.DECK_MISSING)
        if (profile.fields.keys != fields.toSet()) return AnkiStatus.Broken(AnkiProblem.FIELDS_CHANGED)
        return AnkiStatus.Ready
    }

    /** Returns every broken configured profile across [languages] for Home screen warnings. */
    suspend fun allProfileProblems(languages: List<Language>): List<ProfileProblem> = buildList {
        for (language in languages) {
            val langSettings = languageSettings(language)
            for (profile in langSettings.profiles) {
                val status = profileStatus(language, profile) as? AnkiStatus.Broken ?: continue
                add(
                    ProfileProblem(
                        language = language,
                        profileId = profile.id,
                        profileName = profile.displayName(),
                        kind = profile.kind,
                        problem = status.problem,
                    ),
                )
            }
        }
    }

    suspend fun sentenceAudioStartStatus(language: Language): SentenceAudioStartStatus {
        val langSettings = languageSettings(language)
        val active = langSettings.activeProfile ?: return SentenceAudioStartStatus.NotConfigured

        suspend fun readyAlternatives(): List<String> = langSettings.profiles
            .filter { it.id != active.id && it.usesMarker(FieldTemplate.SENTENCE_AUDIO) }
            .filter { profileStatus(language, it) == AnkiStatus.Ready }
            .map { it.displayName() }

        if (!active.usesMarker(FieldTemplate.SENTENCE_AUDIO)) {
            val others = readyAlternatives()
            return if (others.isNotEmpty()) {
                SentenceAudioStartStatus.AvailableInOtherProfile(others)
            } else {
                SentenceAudioStartStatus.NotConfigured
            }
        }
        return when (val status = profileStatus(language, active)) {
            AnkiStatus.Ready -> {
                if (activeProfile(language)?.effectiveForTarget() != active.effectiveForTarget()) {
                    SentenceAudioStartStatus.NotConfigured
                } else {
                    SentenceAudioStartStatus.Ready
                }
            }
            is AnkiStatus.Broken -> {
                if (status.problem == AnkiProblem.NAMINORI_OFFLINE) {
                    val others = readyAlternatives()
                    if (others.isNotEmpty()) {
                        SentenceAudioStartStatus.AvailableInOtherProfile(others)
                    } else {
                        SentenceAudioStartStatus.Broken(status.problem)
                    }
                } else {
                    SentenceAudioStartStatus.Broken(status.problem)
                }
            }
            AnkiStatus.NoAnswer -> SentenceAudioStartStatus.NoAnswer
            AnkiStatus.NotConfigured -> {
                val others = readyAlternatives()
                if (others.isNotEmpty()) {
                    SentenceAudioStartStatus.AvailableInOtherProfile(others)
                } else {
                    SentenceAudioStartStatus.NotConfigured
                }
            }
        }
    }

    /**
     * Asks AnkiDroid about every part of [language]'s active (or specified [profileId]) Anki setup.
     * Only reads: nothing is added to the collection.
     */
    suspend fun check(language: Language, profileId: String? = null): AnkiCheck {
        when (anki.availability()) {
            AnkiAvailability.NOT_INSTALLED -> return AnkiCheck(installed = CheckOutcome.FAILED)
            AnkiAvailability.NO_PERMISSION -> return AnkiCheck(installed = CheckOutcome.PASSED, access = CheckOutcome.FAILED)
            AnkiAvailability.READY -> Unit
        }
        val langSettings = languageSettings(language)
        val profile = (profileId?.let { langSettings.profile(it) } ?: langSettings.activeProfile)
            ?.takeIf { it.kind == FlashcardProfileKind.ANKI }
        val deckId = profile?.deckId
        val modelId = profile?.modelId
        val decks = if (deckId != null) anki.decks() else emptyList()
        val deck = decks.firstOrNull { it.id == deckId }
        val models = if (modelId != null) anki.models() else emptyList()
        val fields = if (modelId != null) anki.fields(modelId) else emptyList()
        if (modelId != null) {
            synchronized(fieldCache) { if (fields.isEmpty()) fieldCache.remove(modelId) else fieldCache[modelId] = fields }
        }
        val model = when {
            modelId == null -> CheckOutcome.NOT_CHOSEN
            fields.isNotEmpty() -> CheckOutcome.PASSED
            models.isEmpty() -> CheckOutcome.NO_ANSWER
            else -> CheckOutcome.FAILED
        }
        val profileFields = profile?.fields.orEmpty()
        val missing = profileFields.keys.filter { it !in fields }
        val new = fields.filter { it !in profileFields.keys }
        return AnkiCheck(
            installed = CheckOutcome.PASSED,
            access = CheckOutcome.PASSED,
            deck = when {
                deckId == null -> CheckOutcome.NOT_CHOSEN
                deck != null -> CheckOutcome.PASSED
                decks.isEmpty() -> CheckOutcome.NO_ANSWER
                else -> CheckOutcome.FAILED
            },
            model = model,
            fields = when {
                model != CheckOutcome.PASSED -> CheckOutcome.NOT_CHECKED
                missing.isEmpty() && new.isEmpty() -> CheckOutcome.PASSED
                else -> CheckOutcome.FAILED
            },
            deckName = deck?.name ?: profile?.deckName,
            modelName = models.firstOrNull { it.id == modelId }?.name ?: profile?.modelName,
            missingFields = if (model == CheckOutcome.PASSED) missing else emptyList(),
            newFields = if (model == CheckOutcome.PASSED) new else emptyList(),
        )
    }

    /** Markers used by the active profile; callers skip expensive markers (audio, screenshot) that are unused. */
    suspend fun usedMarkers(language: Language): Set<String> =
        activeProfile(language)?.usedMarkers().orEmpty()

    /** Markers of the first field (AnkiDroid) or word/reading fields (Naminori) used for duplicate checking. */
    suspend fun duplicateCheckMarkers(language: Language): Set<String> {
        val profile = activeProfile(language) ?: return emptySet()
        if (profile.kind == FlashcardProfileKind.NAMINORI) {
            return FieldTemplate.markersIn(profile.naminori.wordTemplate) +
                FieldTemplate.markersIn(profile.naminori.readingTemplate)
        }
        val modelId = profile.modelId ?: return emptySet()
        val first = fieldNames(modelId).firstOrNull() ?: return emptySet()
        return FieldTemplate.markersIn(profile.fields[first].orEmpty())
    }

    /** Markers of [target]'s first field when overwrite duplicate checks can run, or null if skipping is off. */
    suspend fun overwriteDuplicateCheckMarkers(target: NoteTarget): Set<String>? {
        val profile = target.profile
        if (profile.kind != FlashcardProfileKind.ANKI) return null
        if (!profile.configured || !profile.duplicateCheck || profile.duplicateBehavior != DuplicateBehavior.OVERWRITE) {
            return null
        }
        val modelId = profile.modelId ?: return emptySet()
        val first = fieldNames(modelId).firstOrNull() ?: return emptySet()
        return FieldTemplate.markersIn(profile.fields[first].orEmpty())
    }

    /** Existing notes relevant to the add action (AnkiDroid). */
    suspend fun duplicateLookup(
        language: Language,
        values: Map<String, String>,
        alternatePronunciation: Map<String, String> = emptyMap(),
    ): DuplicateLookup {
        val profile = activeProfile(language) ?: return DuplicateLookup.NONE
        if (profile.kind == FlashcardProfileKind.NAMINORI) {
            return checkNaminoriDuplicates(language, listOf(values)).firstOrNull() ?: DuplicateLookup.NONE
        }
        if (!profile.configured || !profile.duplicateCheck || anki.availability() != AnkiAvailability.READY) {
            return DuplicateLookup.NONE
        }
        val existing = duplicatesOrNull(profile, values, alternatePronunciation)
            ?: return DuplicateLookup.FAILED
        if (existing.isEmpty()) return DuplicateLookup.NONE
        val collection = profile.duplicateScope == DuplicateScope.COLLECTION
        if (profile.duplicateBehavior == DuplicateBehavior.OVERWRITE) {
            val decks = if (profile.duplicateScope == DuplicateScope.DECK_ROOT) {
                anki.decks().ifEmpty { return DuplicateLookup.FAILED }
            } else {
                null
            }
            val target = resolveUpdateTarget(profile, existing, decks)
            if (target != null) return DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(target.id))
            if (!profile.deckOnlyCollection || existing.any { profile.deckId in it.deckIds }) return DuplicateLookup.NONE
            return DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, existing.map(ExistingNote::id))
        }
        val checkOtherDeck = collection && (profile.duplicateScopeDeckOnly || profile.duplicateBehavior == DuplicateBehavior.NEW)
        val inScope = if (checkOtherDeck) existing.filter { profile.deckId in it.deckIds } else existing
        val matches = if (profile.duplicateBehavior == DuplicateBehavior.NEW && inScope.isNotEmpty()) existing else inScope
        return if (matches.isEmpty()) {
            DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, existing.map(ExistingNote::id))
        } else {
            DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, matches.map(ExistingNote::id))
        }
    }

    /** Batched Naminori duplicate check across all shown popup entries via cache + `POST /api/v1/vocab/status`. */
    suspend fun checkNaminoriDuplicates(
        language: Language,
        entryValues: List<Map<String, String>>,
    ): List<DuplicateLookup> {
        if (entryValues.isEmpty()) return emptyList()
        val tokenVersion = naminoriSecrets.tokenVersion.value
        val cacheGeneration = naminoriStatusCache.generation
        val profile = activeProfile(language) ?: return List(entryValues.size) { DuplicateLookup.NONE }
        if (profile.kind != FlashcardProfileKind.NAMINORI || !profile.configured || !profile.duplicateCheck) {
            return List(entryValues.size) { DuplicateLookup.NONE }
        }
        if (isOffline() || naminoriClient == null) return List(entryValues.size) { DuplicateLookup.FAILED }
        val token = withContext(Dispatchers.IO) { naminoriSecrets.getToken() }
        if (token == null || tokenVersion != naminoriSecrets.tokenVersion.value) {
            return List(entryValues.size) { DuplicateLookup.FAILED }
        }
        val deckId = profile.naminori.deckId
        val queriesByIndex = entryValues.map { values ->
            val filled = withEmptyKnownMarkers(values, profile.usedMarkers())
            val jp = NaminoriTextFormatter.formatAndTruncate(
                FieldTemplate.render(profile.naminori.wordTemplate, filled),
                NaminoriTextFormatter.MAX_JP,
            )
            val rawKana = NaminoriTextFormatter.formatAndTruncate(
                FieldTemplate.render(profile.naminori.readingTemplate, filled),
                NaminoriTextFormatter.MAX_KANA,
            )
            val kana = NaminoriTextFormatter.resolveKana(jp, rawKana)
            jp to kana
        }

        val results = MutableList<DuplicateLookup?>(entryValues.size) { null }
        val misses = LinkedHashMap<String, NaminoriWordQuery>()
        queriesByIndex.forEachIndexed { index, (jp, kana) ->
            if (jp.isBlank()) {
                results[index] = DuplicateLookup.NONE
                return@forEachIndexed
            }
            val cached = naminoriStatusCache.get(deckId, jp, kana)
            if (cached != null) {
                results[index] = toNaminoriDuplicateLookup(cached)
            } else {
                val query = NaminoriWordQuery(jp, kana)
                misses.putIfAbsent(query.key, query)
            }
        }
        if (misses.isEmpty()) return results.map { it ?: DuplicateLookup.NONE }
        if (naminoriStatusCache.isRateLimited() || naminoriStatusCache.tokenInvalid) {
            return results.map { it ?: DuplicateLookup.FAILED }
        }

        val response = naminoriClient.checkStatus(misses.values.toList(), deckId, tokenOverride = token)
        if (!isCurrentNaminoriDeck(language, deckId) || tokenVersion != naminoriSecrets.tokenVersion.value ||
            cacheGeneration != naminoriStatusCache.generation
        ) {
            return List(entryValues.size) { DuplicateLookup.FAILED }
        }
        fun tokenStillCurrent() = tokenVersion == naminoriSecrets.tokenVersion.value
        when (response) {
            is NaminoriResult.Success -> {
                val fetched = response.value
                val cachePut = LinkedHashMap<Pair<String, String>, com.vpr.screenlate.core.anki.naminori.NaminoriWordStatus>()
                for ((key, query) in misses) {
                    val status = fetched[key]
                    if (status != null) {
                        cachePut[query.jp to query.kana] = status
                    }
                }
                naminoriStatusCache.updateIf(cacheGeneration, ::tokenStillCurrent) {
                    clearTokenInvalid()
                    clearDeckMissing()
                    if (cachePut.isNotEmpty()) putAll(deckId, cachePut)
                }
                queriesByIndex.forEachIndexed { index, (jp, kana) ->
                    if (results[index] != null) return@forEachIndexed
                    val status = fetched["$jp\u0000$kana"]
                    results[index] = if (status != null) toNaminoriDuplicateLookup(status) else DuplicateLookup.NONE
                }
            }
            is NaminoriResult.Failure -> {
                naminoriStatusCache.updateIf(cacheGeneration, ::tokenStillCurrent) {
                    handleNaminoriErrorSideEffects(response.error)
                }
                return results.map { it ?: DuplicateLookup.FAILED }
            }
        }
        return results.map { it ?: DuplicateLookup.NONE }
    }

    private fun toNaminoriDuplicateLookup(
        status: com.vpr.screenlate.core.anki.naminori.NaminoriWordStatus,
    ): DuplicateLookup = when {
        status.card -> DuplicateLookup(
            kind = DuplicateMatchKind.NAMINORI_EXISTS,
            noteIds = emptyList(),
            naminoriCardId = status.cardId,
            naminoriDeckName = status.deckName,
        )
        status.elsewhereName != null -> DuplicateLookup(
            kind = DuplicateMatchKind.OTHER_DECK_ONLY,
            noteIds = emptyList(),
            naminoriDeckName = status.elsewhereName,
        )
        else -> DuplicateLookup.NONE
    }

    /** Matches that participate in the configured duplicate action. */
    suspend fun duplicateIds(language: Language, values: Map<String, String>): List<Long> =
        duplicateLookup(language, values).takeIf { it.kind == DuplicateMatchKind.IN_TARGET_DECK }?.noteIds.orEmpty()

    private val FlashcardProfile.deckOnlyCollection: Boolean
        get() = duplicateScope == DuplicateScope.COLLECTION && duplicateScopeDeckOnly

    /**
     * Returns true if an existing duplicate note would be updated by [DuplicateBehavior.OVERWRITE] and
     * none of the fields containing `{sentence-audio}` would accept a newly recorded clip.
     */
    suspend fun shouldSkipSentenceAudioForDuplicate(language: Language, values: Map<String, String>): Boolean =
        shouldSkipSentenceAudioForDuplicate(freezeTarget(language), values)

    suspend fun shouldSkipSentenceAudioForDuplicate(
        target: NoteTarget,
        values: Map<String, String>,
        alternatePronunciation: Map<String, String> = emptyMap(),
    ): Boolean {
        val profile = target.profile
        if (profile.kind != FlashcardProfileKind.ANKI) return false
        if (!profile.configured || !profile.duplicateCheck || profile.duplicateBehavior != DuplicateBehavior.OVERWRITE) {
            return false
        }
        val existing = duplicatesOrNull(profile, values, alternatePronunciation) ?: return false
        val decks = if (profile.duplicateScope == DuplicateScope.DECK_ROOT) {
            anki.decks().ifEmpty { return false }
        } else {
            null
        }
        val updateTarget = resolveUpdateTarget(profile, existing, decks) ?: return false
        val modelId = profile.modelId ?: return false
        val names = fieldNames(modelId)
        val audioFieldIndices = names.mapIndexedNotNull { index, name ->
            val template = profile.fields[name].orEmpty()
            if (FieldTemplate.SENTENCE_AUDIO in FieldTemplate.markersIn(template)) index else null
        }
        if (audioFieldIndices.isEmpty()) return false
        return audioFieldIndices.all { index ->
            val name = names[index]
            val mode = profile.overwriteModes[name] ?: OverwriteMode.COALESCE
            val existingValue = updateTarget.fields.getOrElse(index) { "" }
            mode == OverwriteMode.SKIP || (mode == OverwriteMode.COALESCE && existingValue.isNotEmpty())
        }
    }

    /** Picks the existing note that [DuplicateBehavior.OVERWRITE] would update, or null if a new note would be added. */
    private suspend fun resolveUpdateTarget(
        profile: FlashcardProfile,
        existing: List<ExistingNote>,
        decks: List<AnkiDeck>? = null,
    ): ExistingNote? {
        val modelId = profile.modelId ?: return null
        val deckId = profile.deckId ?: return null
        val matchingModelNotes = existing.filter { it.modelId == modelId }
        val targetDecks = targetDeckIds(profile, deckId, decks)
        val inDeckNote = matchingModelNotes.filter { note -> note.deckIds.any { it in targetDecks } }
            .maxByOrNull { it.id }
        return when {
            inDeckNote != null -> inDeckNote
            profile.duplicateScope == DuplicateScope.COLLECTION && !profile.duplicateScopeDeckOnly ->
                matchingModelNotes.maxByOrNull { it.id }
            else -> null
        }
    }

    /**
     * Adds a note with [language]'s active profile.
     *
     * @param force add a new note even if the settings prevent duplicates.
     */
    suspend fun add(language: Language, request: NoteRequest, force: Boolean = false): AddResult =
        add(freezeTarget(language), request, force)

    /** [onWriteAttempt] runs on the caller's dispatcher immediately before a collection/remote mutation attempt. */
    suspend fun add(target: NoteTarget, request: NoteRequest, force: Boolean = false, onWriteAttempt: () -> Unit = {}): AddResult {
        return when (val prepared = prepare(target, request, force)) {
            is NotePreparationResult.Ready -> write(prepared.note, onWriteAttempt = onWriteAttempt)
            is NotePreparationResult.Stopped -> prepared.result
            is NotePreparationResult.MediaFailed -> AddResult.Failed("Failed to transfer note media to Anki")
        }
    }

    /** Transfers media (for Anki) and renders a note without attempting a mutation. */
    suspend fun prepare(target: NoteTarget, request: NoteRequest, force: Boolean = false): NotePreparationResult =
        preparation(target, request, force).prepare()

    /** Retains successful media copies/uploads across safe retries for these frozen inputs. */
    fun preparation(target: NoteTarget, request: NoteRequest, force: Boolean = false): NotePreparation =
        NotePreparation(this, target, request.copy(values = request.values.toMap()), force)

    internal suspend fun prepare(preparation: NotePreparation, sentenceAudio: SentenceAudioAttachment): NotePreparationResult {
        val target = preparation.target
        val request = preparation.request.copy(sentenceAudio = sentenceAudio)
        currentCoroutineContext().ensureActive()
        if (!isCurrent(target)) return NotePreparationResult.Stopped(AddResult.ConfigurationChanged)
        return when (target.kind) {
            FlashcardProfileKind.ANKI -> prepareAnki(preparation, target, request)
            FlashcardProfileKind.NAMINORI -> prepareNaminori(preparation, target, request)
        }
    }

    private suspend fun prepareNaminori(
        preparation: NotePreparation,
        target: NoteTarget,
        request: NoteRequest,
    ): NotePreparationResult {
        val profile = target.profile
        if (target.language != Language.JAPANESE || !profile.configured) {
            return NotePreparationResult.Stopped(AddResult.NotConfigured)
        }
        if (naminoriSecrets.isCorrupted()) {
            return NotePreparationResult.Stopped(AddResult.NaminoriFailed(NaminoriError.NoToken))
        }
        if (!naminoriSecrets.hasToken()) {
            return NotePreparationResult.Stopped(
                if (profile.naminori.tokenPreviouslyConfigured) {
                    AddResult.NaminoriFailed(NaminoriError.NoToken)
                } else {
                    AddResult.NotConfigured
                },
            )
        }
        if (isOffline()) {
            return NotePreparationResult.Stopped(AddResult.NaminoriFailed(NaminoriError.Offline))
        }
        if (request.sentenceAudio is SentenceAudioAttachment.Failed) {
            return NotePreparationResult.MediaFailed(NoteMediaRole.SENTENCE)
        }
        val cfg = profile.naminori
        val sentenceAudioFile = if (cfg.includeSentenceAudio && request.sentenceAudio is SentenceAudioAttachment.Attached) {
            val file = request.sentenceAudio.file
            if (file.length() > NaminoriMediaPrep.MAX_UPLOAD_BYTES) {
                return NotePreparationResult.Stopped(AddResult.NaminoriFailed(NaminoriError.PayloadTooLarge))
            }
            file
        } else {
            null
        }
        val values = withEmptyKnownMarkers(request.values, target.markers)
        val jp = NaminoriTextFormatter.formatAndTruncate(
            FieldTemplate.render(cfg.wordTemplate, values),
            NaminoriTextFormatter.MAX_JP,
        )
        if (jp.isBlank()) {
            return NotePreparationResult.Stopped(AddResult.NaminoriFailed(NaminoriError.BadResponse))
        }
        val rawKana = NaminoriTextFormatter.formatAndTruncate(
            FieldTemplate.render(cfg.readingTemplate, values),
            NaminoriTextFormatter.MAX_KANA,
        )
        val kana = NaminoriTextFormatter.resolveKana(jp, rawKana)
        val rawRu = NaminoriTextFormatter.formatAndTruncate(
            FieldTemplate.render(cfg.fallbackMeaningTemplate, values),
            NaminoriTextFormatter.MAX_RU,
        )
        val ru = NaminoriTextFormatter.resolveFallbackMeaning(rawRu, jp)
        val written = NaminoriTextFormatter.resolveWritten(jp, request.matchedText, request.hasDeinflectionTrace)
        val selection = if (cfg.customMeaningEnabled) {
            NaminoriTextFormatter.formatAndTruncate(
                FieldTemplate.render(cfg.customMeaningTemplate, values),
                NaminoriTextFormatter.MAX_SELECTION,
            ).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val snippet = if (cfg.sentenceEnabled) {
            NaminoriTextFormatter.formatAndTruncate(
                FieldTemplate.render(cfg.sentenceTemplate, values),
                NaminoriTextFormatter.MAX_SNIPPET,
            ).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val sourceTitle = if (cfg.sourceTitleEnabled) {
            NaminoriTextFormatter.formatAndTruncate(
                FieldTemplate.render(cfg.sourceTitleTemplate, values),
                NaminoriTextFormatter.MAX_SOURCE_TITLE,
            ).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val tags = profile.tags.split(' ', ',').map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val screenshotFile = if (cfg.includeScreenshot) request.screenshot else null
        val wordAudioFile = if (cfg.includeWordAudio) request.audio?.file else null

        if (!isCurrent(target)) return NotePreparationResult.Stopped(AddResult.ConfigurationChanged)
        val payload = NaminoriPreparedPayload(
            jp = jp,
            kana = kana,
            ru = ru,
            written = written,
            deckId = cfg.deckId,
            selection = selection,
            snippet = snippet,
            sourceTitle = sourceTitle,
            tags = tags,
            screenshot = screenshotFile,
            wordAudio = wordAudioFile,
            sentenceAudio = sentenceAudioFile,
        )
        return NotePreparationResult.Ready(
            PreparedNote(
                preparation = preparation,
                names = emptyList(),
                fields = emptyList(),
                tags = tags.toSet(),
                updateId = null,
                keepsSentenceAudioFields = false,
                screenshotTransferFailed = false,
                pronunciationTransferFailed = false,
                naminoriPayload = payload,
            ),
        )
    }

    private suspend fun prepareAnki(
        preparation: NotePreparation,
        target: NoteTarget,
        request: NoteRequest,
    ): NotePreparationResult {
        val force = preparation.force
        val availability = anki.availability()
        if (availability != AnkiAvailability.READY) return NotePreparationResult.Stopped(AddResult.Unavailable(availability))
        val profile = target.profile
        val modelId = profile.modelId
        val deckId = profile.deckId
        if (!profile.configured || modelId == null || deckId == null) return NotePreparationResult.Stopped(AddResult.NotConfigured)

        return runCatching {
            val names = anki.fields(modelId)
            synchronized(fieldCache) { if (names.isEmpty()) fieldCache.remove(modelId) else fieldCache[modelId] = names }
            if (names.isEmpty()) {
                return if (anki.models().isEmpty()) {
                    NotePreparationResult.Stopped(AddResult.Failed("AnkiDroid did not answer"))
                } else {
                    NotePreparationResult.Stopped(AddResult.NotConfigured)
                }
            }
            if (profile.fields.keys != names.toSet()) {
                return NotePreparationResult.Stopped(AddResult.NotConfigured)
            }
            val decks = anki.decks()
            if (decks.isEmpty()) {
                return NotePreparationResult.Stopped(AddResult.Failed("AnkiDroid did not answer"))
            }
            if (decks.none { it.id == deckId }) {
                return NotePreparationResult.Stopped(AddResult.NotConfigured)
            }
            val existing = if (profile.duplicateCheck && !force && profile.duplicateBehavior != DuplicateBehavior.NEW) {
                duplicatesOrNull(profile, request.values, request.alternatePronunciation)
                    ?: return NotePreparationResult.Stopped(AddResult.DuplicateCheckFailed)
            } else {
                emptyList()
            }
            if (existing.isNotEmpty() && profile.duplicateBehavior == DuplicateBehavior.PREVENT) {
                val blocked = if (profile.deckOnlyCollection) existing.filter { deckId in it.deckIds } else existing
                if (blocked.isNotEmpty()) return NotePreparationResult.Stopped(AddResult.Duplicate(blocked.map(ExistingNote::id)))
            }

            val values = request.values.toMutableMap()
            val used = target.markers
            var screenshotTransferFailed = false
            if ("screenshot" in used && request.screenshot != null) {
                val image = copyMedia(
                    preparation, NoteMediaRole.SCREENSHOT, request.screenshot,
                    "screenlate_${System.currentTimeMillis()}", AnkiDroid.MediaKind.IMAGE,
                )
                if (image == null) screenshotTransferFailed = true else values["screenshot"] = image
            }
            var pronunciationTransferFailed = false
            if ("audio" in used && request.audio != null) {
                val name = "screenlate_${request.audio.file.nameWithoutExtension}"
                val audio = copyMedia(preparation, NoteMediaRole.PRONUNCIATION, request.audio.file, name, AnkiDroid.MediaKind.AUDIO)
                if (audio == null) pronunciationTransferFailed = true else values["audio"] = audio
            }
            if (request.sentenceAudio is SentenceAudioAttachment.Failed) {
                return NotePreparationResult.MediaFailed(NoteMediaRole.SENTENCE)
            }
            if (FieldTemplate.SENTENCE_AUDIO in used && request.sentenceAudio is SentenceAudioAttachment.Attached) {
                val file = request.sentenceAudio.file
                val name = "screenlate_${file.nameWithoutExtension}"
                val mediaRef = copyMedia(preparation, NoteMediaRole.SENTENCE, file, name, AnkiDroid.MediaKind.AUDIO)
                    ?: return NotePreparationResult.MediaFailed(NoteMediaRole.SENTENCE)
                values[FieldTemplate.SENTENCE_AUDIO] = mediaRef
            }
            for (marker in used) {
                if (FieldTemplate.isKnown(marker)) values.putIfAbsent(marker, "")
            }

            val fields = names.map { name -> FieldTemplate.render(profile.fields[name].orEmpty(), values) }
            val tags = profile.tags.split(' ', ',').filter { it.isNotBlank() }.toSet()
            val targetNote = if (profile.duplicateBehavior == DuplicateBehavior.OVERWRITE) {
                resolveUpdateTarget(profile, existing, decks)
            } else {
                null
            }

            var keptSentenceFields = false
            val output = if (targetNote != null) {
                names.mapIndexed { index, name ->
                    val template = profile.fields[name].orEmpty()
                    val markers = FieldTemplate.markersIn(template)
                    val existingValue = targetNote.fields.getOrElse(index) { "" }
                    if (request.sentenceAudio !is SentenceAudioAttachment.Attached &&
                        FieldTemplate.SENTENCE_AUDIO in markers &&
                        existingValue.isNotEmpty()
                    ) {
                        keptSentenceFields = true
                        existingValue
                    } else if ((screenshotTransferFailed && "screenshot" in markers) ||
                        (pronunciationTransferFailed && "audio" in markers)
                    ) {
                        existingValue
                    } else {
                        val mode = profile.overwriteModes[name] ?: OverwriteMode.COALESCE
                        mode.apply(existingValue, fields[index])
                    }
                }
            } else {
                fields
            }
            if (!isCurrent(target)) return NotePreparationResult.Stopped(AddResult.ConfigurationChanged)
            NotePreparationResult.Ready(
                PreparedNote(preparation, names.toList(), output.toList(), tags.toSet(), targetNote?.id,
                    keptSentenceFields, screenshotTransferFailed, pronunciationTransferFailed),
            )
        }.getOrElse {
            if (it is CancellationException) throw it
            if (it is MediaTransferException) return NotePreparationResult.MediaFailed(it.role)
            NotePreparationResult.Stopped(AddResult.Failed(it.message ?: it.javaClass.simpleName))
        }
    }

    private fun withEmptyKnownMarkers(values: Map<String, String>, used: Set<String>): Map<String, String> {
        val copy = values.toMutableMap()
        for (marker in used) {
            if (FieldTemplate.isKnown(marker)) copy.putIfAbsent(marker, "")
        }
        return copy
    }

    private class MediaTransferException(val role: NoteMediaRole) : Exception("Anki media transfer failed")

    private suspend fun copyMedia(preparation: NotePreparation, role: NoteMediaRole, file: File, name: String, kind: AnkiDroid.MediaKind): String? {
        preparation.copied[role]?.takeIf { it.first == file }?.let { return it.second }
        return try {
            anki.addMedia(file, name, kind)?.also { preparation.copied[role] = file to it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { throw MediaTransferException(role) }
    }

    /** Rechecks the destination, then submits this preparation once. Never retries a provider mutation. */
    suspend fun write(note: PreparedNote, deadline: NoteWriteDeadline? = null, onWriteAttempt: () -> Unit = {}): AddResult {
        currentCoroutineContext().ensureActive()
        if (note.owner !== this) return AddResult.Rejected
        if (!writeLock.tryLock()) return AddResult.WriteInProgress
        return try {
            if (!note.claim()) AddResult.Rejected else writeClaimed(note, deadline, onWriteAttempt)
        } finally {
            writeLock.unlock()
        }
    }

    private suspend fun writeClaimed(note: PreparedNote, deadline: NoteWriteDeadline?, onWriteAttempt: () -> Unit): AddResult {
        return if (note.naminoriPayload != null) {
            writeClaimedNaminori(note, note.naminoriPayload, onWriteAttempt)
        } else {
            writeClaimedAnki(note, deadline, onWriteAttempt)
        }
    }

    private suspend fun writeClaimedNaminori(
        note: PreparedNote,
        payload: NaminoriPreparedPayload,
        onWriteAttempt: () -> Unit,
    ): AddResult {
        val client = naminoriClient ?: return AddResult.NotConfigured
        val cacheGeneration = naminoriStatusCache.generation
        if (!isCurrent(note.target)) return AddResult.ConfigurationChanged
        if (isOffline()) return AddResult.NaminoriFailed(NaminoriError.Offline)
        // Every request in one write uses the same account, even if credentials change after submission.
        val token = withContext(Dispatchers.IO) { naminoriSecrets.getToken() }
        fun tokenStillCurrent() = naminoriSecrets.tokenVersion.value == note.target.tokenVersion
        if (!tokenStillCurrent()) return AddResult.ConfigurationChanged
        if (token == null) return AddResult.NaminoriFailed(NaminoriError.NoToken)
        suspend fun recordFailure(error: NaminoriError) {
            if (isCurrentNaminoriDeck(note.target.language, payload.deckId)) {
                naminoriStatusCache.updateIf(cacheGeneration, ::tokenStillCurrent) { handleNaminoriErrorSideEffects(error) }
            }
        }
        if (!beginMutation(note.target, onWriteAttempt)) return AddResult.ConfigurationChanged

        return withContext(NonCancellable + Dispatchers.IO) {
            val preparation = note.preparation
            var imageUrl: String? = null
            if (payload.screenshot != null) {
                val cached = preparation.uploadedNaminoriMedia[NoteMediaRole.SCREENSHOT]
                    ?.takeIf { it.first == payload.screenshot }?.second
                if (cached != null) {
                    imageUrl = cached
                } else {
                    val preparedImg = imageCompressor.prepareForUpload(payload.screenshot, tempDirProvider())
                        ?: return@withContext AddResult.NaminoriFailed(NaminoriError.PayloadTooLarge)
                    try {
                        val key = preparation.idempotencyKey(NoteMediaRole.SCREENSHOT)
                        when (val res = client.uploadMedia(preparedImg.file, preparedImg.mimeType, key, tokenOverride = token)) {
                            is NaminoriResult.Success -> {
                                imageUrl = res.value
                                preparation.uploadedNaminoriMedia[NoteMediaRole.SCREENSHOT] = payload.screenshot to res.value
                            }
                            is NaminoriResult.Failure -> {
                                recordFailure(res.error)
                                return@withContext AddResult.NaminoriFailed(res.error)
                            }
                        }
                    } finally {
                        if (preparedImg.deleteAfter) preparedImg.file.delete()
                    }
                }
            }

            var wordAudioUrl: String? = null
            var silentAudioDropped = false
            if (payload.wordAudio != null && payload.wordAudio.exists()) {
                val cached = preparation.uploadedNaminoriMedia[NoteMediaRole.PRONUNCIATION]
                    ?.takeIf { it.first == payload.wordAudio }?.second
                if (cached != null) {
                    wordAudioUrl = cached
                } else if (payload.wordAudio.length() <= NaminoriMediaPrep.MAX_UPLOAD_BYTES) {
                    val key = preparation.idempotencyKey(NoteMediaRole.PRONUNCIATION)
                    val mime = NaminoriMediaPrep.guessAudioMimeType(payload.wordAudio)
                    when (val res = client.uploadMedia(payload.wordAudio, mime, key, tokenOverride = token)) {
                        is NaminoriResult.Success -> {
                            wordAudioUrl = res.value
                            preparation.uploadedNaminoriMedia[NoteMediaRole.PRONUNCIATION] = payload.wordAudio to res.value
                        }
                        is NaminoriResult.Failure -> {
                            if (res.error == NaminoriError.SilentAudio) {
                                silentAudioDropped = true
                            } else {
                                recordFailure(res.error)
                                return@withContext AddResult.NaminoriFailed(res.error)
                            }
                        }
                    }
                }
            }

            var sentenceAudioUrl: String? = null
            if (payload.sentenceAudio != null && payload.sentenceAudio.exists()) {
                val cached = preparation.uploadedNaminoriMedia[NoteMediaRole.SENTENCE]
                    ?.takeIf { it.first == payload.sentenceAudio }?.second
                if (cached != null) {
                    sentenceAudioUrl = cached
                } else if (payload.sentenceAudio.length() > NaminoriMediaPrep.MAX_UPLOAD_BYTES) {
                    return@withContext AddResult.NaminoriFailed(NaminoriError.PayloadTooLarge)
                } else {
                    val key = preparation.idempotencyKey(NoteMediaRole.SENTENCE)
                    val mime = NaminoriMediaPrep.guessAudioMimeType(payload.sentenceAudio)
                    when (val res = client.uploadMedia(payload.sentenceAudio, mime, key, tokenOverride = token)) {
                        is NaminoriResult.Success -> {
                            sentenceAudioUrl = res.value
                            preparation.uploadedNaminoriMedia[NoteMediaRole.SENTENCE] = payload.sentenceAudio to res.value
                        }
                        is NaminoriResult.Failure -> {
                            if (res.error == NaminoriError.SilentAudio) {
                                silentAudioDropped = true
                            } else {
                                recordFailure(res.error)
                                return@withContext AddResult.NaminoriFailed(res.error)
                            }
                        }
                    }
                }
            }

            val mineRequest = NaminoriMineRequest(
                jp = payload.jp,
                kana = payload.kana,
                ru = payload.ru,
                written = payload.written,
                deckId = payload.deckId,
                selection = payload.selection,
                wordAudio = wordAudioUrl,
                text = payload.buildMineText(imageUrl, sentenceAudioUrl),
            )
            when (val mined = client.mineWord(mineRequest, tokenOverride = token)) {
                is NaminoriResult.Failure -> {
                    recordFailure(mined.error)
                    AddResult.NaminoriFailed(mined.error)
                }
                is NaminoriResult.Success -> {
                    val resp = mined.value
                    if (isCurrentNaminoriDeck(note.target.language, payload.deckId)) {
                        naminoriStatusCache.updateIf(cacheGeneration, ::tokenStillCurrent) {
                            clearTokenInvalid()
                            clearDeckMissing()
                            markExists(payload.deckId, payload.jp, payload.kana, resp.cardId, resp.deckName)
                        }
                    }
                    var tagsFailed = false
                    if (payload.tags.isNotEmpty()) {
                        val tagResult = client.addTags(resp.cardId, payload.tags, tokenOverride = token)
                        if (tagResult is NaminoriResult.Failure) tagsFailed = true
                    }
                    try {
                        settingsRepository.rememberSavedNaminoriNote(
                            note.target.language,
                            note.target.profileId,
                            LastSavedNote.Naminori(
                                cardId = resp.cardId,
                                deckId = resp.deckId ?: payload.deckId,
                                deckName = resp.deckName,
                            ),
                            tokenStillCurrent = ::tokenStillCurrent,
                        )
                    } catch (_: java.io.IOException) {
                        // Shortcut is best-effort.
                    }
                    AddResult.AddedNaminori(
                        cardId = resp.cardId,
                        deckId = resp.deckId ?: payload.deckId,
                        deckName = resp.deckName,
                        addedAsExample = resp.status == "exists",
                        silentAudioDropped = silentAudioDropped,
                        tagsFailed = tagsFailed,
                    )
                }
            }
        }
    }

    private suspend fun isCurrentNaminoriDeck(language: Language, deckId: String?): Boolean = try {
        activeProfile(language)?.let { it.kind == FlashcardProfileKind.NAMINORI && it.naminori.deckId == deckId } == true
    } catch (_: java.io.IOException) {
        false
    }

    private fun handleNaminoriErrorSideEffects(error: NaminoriError) {
        when (error) {
            NaminoriError.Unauthorized -> naminoriStatusCache.markTokenInvalid()
            NaminoriError.DeckNotFound -> naminoriStatusCache.markDeckMissing()
            is NaminoriError.RateLimited -> naminoriStatusCache.recordRateLimit(error.retryAfterSec)
            else -> Unit
        }
    }

    private suspend fun writeClaimedAnki(
        note: PreparedNote,
        deadline: NoteWriteDeadline?,
        onWriteAttempt: () -> Unit,
    ): AddResult {
        return runCatching {
            if (!isCurrent(note.target)) return AddResult.ConfigurationChanged
            val availability = anki.availability()
            if (availability != AnkiAvailability.READY) return AddResult.Unavailable(availability)
            val profile = note.target.profile
            val model = checkNotNull(profile.modelId)
            val deck = checkNotNull(profile.deckId)
            val fields = anki.fields(model)
            if (fields.isEmpty() && anki.models().isEmpty()) return AddResult.Failed("AnkiDroid did not answer")
            if (fields != note.names) return AddResult.NotConfigured
            val decks = anki.decks()
            if (decks.isEmpty()) return AddResult.Failed("AnkiDroid did not answer")
            if (decks.none { it.id == deck }) return AddResult.NotConfigured
            if (!beginMutation(note.target, onWriteAttempt)) return AddResult.ConfigurationChanged
            withContext(NonCancellable) {
                if (deadline == null) submit(note, model, deck)
                else submitWithDeadline(note, model, deck, deadline)
            }
        }.getOrElse {
            if (it is CancellationException) throw it
            AddResult.Failed(it.message ?: it.javaClass.simpleName)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun submitWithDeadline(note: PreparedNote, model: Long, deck: Long, deadline: NoteWriteDeadline): AddResult {
        val response = CoroutineScope(currentCoroutineContext().minusKey(Job)).async {
            runCatching { submit(note, model, deck) }.getOrElse { AddResult.Failed("AnkiDroid write failed") }
        }
        val confirmed = withTimeoutOrNull(deadline.timeoutMillis) { response.await() }
        if (confirmed != null) return confirmed
        response.invokeOnCompletion { error ->
            if (error == null) deadline.onLateResult(response.getCompleted())
        }
        return AddResult.Unconfirmed
    }

    private suspend fun submit(note: PreparedNote, model: Long, deck: Long): AddResult {
        val updateId = note.updateId
        val id = if (updateId != null) {
            if (!anki.updateNote(updateId, note.fields, note.tags)) return AddResult.Rejected
            updateId
        } else {
            anki.addNote(model, deck, note.fields, note.tags) ?: return AddResult.Rejected
        }
        try {
            settingsRepository.rememberSavedNote(LastSavedNote.Anki(id))
        } catch (_: java.io.IOException) {
            // The note was already saved. The shortcut is best-effort.
        }
        return if (updateId == null) AddResult.Added(id) else AddResult.Updated(id)
    }

    private suspend fun beginMutation(target: NoteTarget, onWriteAttempt: () -> Unit): Boolean {
        if (!isCurrent(target)) return false
        currentCoroutineContext().ensureActive()
        onWriteAttempt()
        return true
    }

    private suspend fun targetDeckIds(profile: FlashcardProfile, deckId: Long, knownDecks: List<AnkiDeck>?): Set<Long> {
        if (profile.duplicateScope != DuplicateScope.DECK_ROOT) return setOf(deckId)
        val decks = knownDecks ?: anki.decks()
        val deckName = decks.firstOrNull { it.id == deckId }?.name ?: return setOf(deckId)
        val root = deckName.substringBefore(DECK_SEPARATOR)
        return decks.filter { it.name == root || it.name.startsWith(root + DECK_SEPARATOR) }.mapTo(mutableSetOf()) { it.id }
    }

    private suspend fun duplicatesOrNull(
        profile: FlashcardProfile,
        values: Map<String, String>,
        alternatePronunciation: Map<String, String>,
    ): List<ExistingNote>? {
        val modelId = profile.modelId ?: return emptyList()
        val deckId = profile.deckId ?: return emptyList()
        val firstFieldName = fieldNames(modelId).firstOrNull() ?: return null
        val template = profile.fields[firstFieldName].orEmpty()
        val missing = FieldTemplate.markersIn(template).filter { FieldTemplate.isKnown(it) && it !in values }
        val filled = values + missing.associateWith { "" }
        val keys = setOf(
            FieldTemplate.render(template, filled),
            FieldTemplate.render(template, filled + alternatePronunciation),
        ).filter(String::isNotBlank)
        if (keys.isEmpty()) return emptyList()
        val models = if (profile.duplicateAllModels) anki.models().map { it.id } else listOf(modelId)
        if (models.isEmpty()) return null
        val found = mutableListOf<ExistingNote>()
        for (key in keys) {
            val matches = anki.findDuplicatesOrNull(key, models, profile.duplicateScope, deckId) ?: return null
            found += matches
        }
        return found.distinctBy(ExistingNote::id)
    }

    private suspend fun fieldNames(modelId: Long): List<String> =
        synchronized(fieldCache) { fieldCache[modelId] } ?: anki.fields(modelId).also { fields ->
            if (fields.isNotEmpty()) synchronized(fieldCache) { fieldCache[modelId] = fields }
        }

    /** Forgets cached note type fields and Naminori status cache. */
    fun invalidate() {
        synchronized(fieldCache) { fieldCache.clear() }
        naminoriStatusCache.invalidateAll()
    }

    fun invalidateNaminori() {
        naminoriStatusCache.invalidateAll()
    }

    companion object {
        const val DECK_SEPARATOR = "::"
    }
}

enum class DuplicateMatchKind { NONE, IN_TARGET_DECK, OTHER_DECK_ONLY, CHECK_FAILED, NAMINORI_EXISTS }

data class DuplicateLookup(
    val kind: DuplicateMatchKind,
    val noteIds: List<Long>,
    val naminoriCardId: String? = null,
    val naminoriDeckName: String? = null,
) {
    companion object {
        val NONE = DuplicateLookup(DuplicateMatchKind.NONE, emptyList())
        val FAILED = DuplicateLookup(DuplicateMatchKind.CHECK_FAILED, emptyList())
    }
}
