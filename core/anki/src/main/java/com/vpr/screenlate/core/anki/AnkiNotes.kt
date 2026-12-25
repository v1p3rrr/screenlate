package com.vpr.screenlate.core.anki

import com.vpr.screenlate.core.anki.audio.AudioClip
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.AnkiSettings
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.settings.DuplicateScope
import com.vpr.screenlate.core.anki.settings.OverwriteMode
import com.vpr.screenlate.core.common.Language
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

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
 * `{audio}`) are filled from the files after they are copied into AnkiDroid.
 */
data class NoteRequest(
    val values: Map<String, String>,
    val screenshot: File? = null,
    val audio: AudioClip? = null,
    val sentenceAudio: SentenceAudioAttachment = SentenceAudioAttachment.None,
    val alternatePronunciation: Map<String, String> = emptyMap(),
)

sealed interface AddResult {
    data class Added(val noteId: Long) : AddResult

    data class Updated(val noteId: Long) : AddResult

    /** Blocked by the duplicate check with [DuplicateBehavior.PREVENT]; [noteIds] are the existing notes. */
    data class Duplicate(val noteIds: List<Long>) : AddResult

    /** An incomplete duplicate check prevented the note from being written. */
    data object DuplicateCheckFailed : AddResult

    data object ConfigurationChanged : AddResult

    data object NotConfigured : AddResult

    data object WriteInProgress : AddResult

    data object Unconfirmed : AddResult

    data class Unavailable(val availability: AnkiAvailability) : AddResult

    /** AnkiDroid answered but did not store the note. */
    data object Rejected : AddResult

    data class Failed(val message: String) : AddResult
}

/** Stops waiting for a provider reply without cancelling or repeating the submitted mutation. */
data class NoteWriteDeadline(val timeoutMillis: Long, val onLateResult: (AddResult) -> Unit = {})

/** Effective destination and write policy captured before preparing a note's attachments. */
class NoteTarget internal constructor(val language: Language, internal val settings: AnkiSettings) {
    val markers: Set<String> = settings.fields.values.flatMapTo(mutableSetOf()) { FieldTemplate.markersIn(it) }
    val pronunciationColorsInAnki: Boolean get() = settings.pronunciationColorsInAnki
}

/** Something that broke in the Anki setup without the user changing Screenlate's settings. */
enum class AnkiProblem { NOT_INSTALLED, NO_PERMISSION, MODEL_MISSING, DECK_MISSING, FIELDS_CHANGED }

sealed interface AnkiStatus {
    data object Ready : AnkiStatus

    /** Anki export was never set up; nothing to warn about. */
    data object NotConfigured : AnkiStatus

    /** AnkiDroid did not answer transiently; retryable, not a broken configuration. */
    data object NoAnswer : AnkiStatus

    data class Broken(val problem: AnkiProblem) : AnkiStatus
}

/** Builds notes from field templates and adds them to AnkiDroid with the configured duplicate handling. */
@Singleton
class AnkiNotes @Inject constructor(
    private val anki: AnkiBackend,
    private val settingsRepository: AnkiSettingsRepository,
) {
    private val fieldCache = mutableMapOf<Long, List<String>>()
    private val writeLock = Mutex()
    val isWriting: Boolean get() = writeLock.isLocked

    suspend fun settings(language: Language): AnkiSettings = settingsRepository.current(language)

    fun cachedLastSavedNoteId(): Long? = settingsRepository.cachedLastSavedNoteId()

    suspend fun lastSavedNoteId(): Long? = settingsRepository.lastSavedNoteId()

    suspend fun forgetSavedNote(id: Long) = settingsRepository.forgetSavedNote(id)

    suspend fun setScreenshotByDefault(language: Language, enabled: Boolean) {
        settingsRepository.update(language) { it.copy(screenshotByDefault = enabled) }
    }

    suspend fun freezeTarget(language: Language): NoteTarget = NoteTarget(language, settings(language).effective())

    fun cachedTarget(language: Language): NoteTarget? = settingsRepository.cachedSettings(language)
        ?.let { NoteTarget(language, it.effective()) }

    /** Checks the stored setup for menus that cannot wait for the AnkiDroid provider; null until the first read. */
    fun cachedUsesMarker(language: Language, marker: String): Boolean? =
        settingsRepository.cachedSettings(language)?.usesMarker(marker)

    fun targetChanged(target: NoteTarget): Flow<Boolean> = settingsRepository.settings(target.language)
        .map { it.effective() != target.settings }

    private suspend fun isCurrent(target: NoteTarget): Boolean = settings(target.language).effective() == target.settings

    private fun AnkiSettings.effective(): AnkiSettings = copy(
        deckName = null, modelName = null, savedTemplates = emptyMap(), screenshotByDefault = false,
        fields = fields.toMap(), overwriteModes = overwriteModes.toMap(),
    )

    /** Whether notes can be added now: AnkiDroid is ready and [language]'s note type still exists. */
    suspend fun ready(language: Language): Boolean {
        val settings = settings(language)
        val modelId = settings.modelId ?: return false
        return settings.configured && anki.availability() == AnkiAvailability.READY && fieldNames(modelId).isNotEmpty()
    }

    /**
     * Checks the configured deck, note type and fields against AnkiDroid. Asks AnkiDroid every time, so it is meant
     * for occasional checks (screen resume, popup opening), not for every note.
     */
    suspend fun status(language: Language): AnkiStatus = status(settings(language))

    suspend fun sentenceAudioStartStatus(language: Language): AnkiStatus {
        val settings = settings(language)
        if (!settings.usesMarker(FieldTemplate.SENTENCE_AUDIO)) return AnkiStatus.NotConfigured
        val status = status(settings)
        return if (status == AnkiStatus.Ready && this.settings(language).effective() != settings.effective()) {
            AnkiStatus.NotConfigured
        } else {
            status
        }
    }

    private suspend fun status(settings: AnkiSettings): AnkiStatus {
        val modelId = settings.modelId
        if (!settings.configured || modelId == null) return AnkiStatus.NotConfigured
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
        if (decks.none { it.id == settings.deckId }) return AnkiStatus.Broken(AnkiProblem.DECK_MISSING)
        if (settings.fields.keys != fields.toSet()) return AnkiStatus.Broken(AnkiProblem.FIELDS_CHANGED)
        return AnkiStatus.Ready
    }

    /**
     * Asks AnkiDroid about every part of [language]'s setup, for the connection check on the Anki page. Only reads:
     * nothing is added to the collection. Items that need a failed one (decks need access) are not checked.
     */
    suspend fun check(language: Language): AnkiCheck {
        when (anki.availability()) {
            AnkiAvailability.NOT_INSTALLED -> return AnkiCheck(installed = CheckOutcome.FAILED)
            AnkiAvailability.NO_PERMISSION -> return AnkiCheck(installed = CheckOutcome.PASSED, access = CheckOutcome.FAILED)
            AnkiAvailability.READY -> Unit
        }
        val settings = settings(language)
        val deckId = settings.deckId
        val modelId = settings.modelId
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
        val missing = settings.fields.keys.filter { it !in fields }
        val new = fields.filter { it !in settings.fields.keys }
        return AnkiCheck(
            installed = CheckOutcome.PASSED,
            access = CheckOutcome.PASSED,
            deck = when {
                deckId == null -> CheckOutcome.NOT_CHOSEN
                deck != null -> CheckOutcome.PASSED
                // AnkiDroid always has a deck; an empty list means it did not answer.
                decks.isEmpty() -> CheckOutcome.NO_ANSWER
                else -> CheckOutcome.FAILED
            },
            model = model,
            fields = when {
                model != CheckOutcome.PASSED -> CheckOutcome.NOT_CHECKED
                missing.isEmpty() && new.isEmpty() -> CheckOutcome.PASSED
                else -> CheckOutcome.FAILED
            },
            deckName = deck?.name ?: settings.deckName,
            modelName = models.firstOrNull { it.id == modelId }?.name ?: settings.modelName,
            missingFields = if (model == CheckOutcome.PASSED) missing else emptyList(),
            newFields = if (model == CheckOutcome.PASSED) new else emptyList(),
        )
    }

    /** Markers used by any field template; callers skip expensive markers (audio, screenshot) that are unused. */
    suspend fun usedMarkers(language: Language): Set<String> =
        settings(language).fields.values.flatMapTo(mutableSetOf()) { FieldTemplate.markersIn(it) }

    /** Markers of the first field, the one the duplicate check compares. */
    suspend fun duplicateCheckMarkers(language: Language): Set<String> {
        val settings = settings(language)
        val modelId = settings.modelId ?: return emptySet()
        val first = fieldNames(modelId).firstOrNull() ?: return emptySet()
        return FieldTemplate.markersIn(settings.fields[first].orEmpty())
    }

    /** Markers of [target]'s first field when overwrite duplicate checks can run, or null if skipping is off. */
    suspend fun overwriteDuplicateCheckMarkers(target: NoteTarget): Set<String>? {
        val settings = target.settings
        if (!settings.configured || !settings.duplicateCheck || settings.duplicateBehavior != DuplicateBehavior.OVERWRITE) {
            return null
        }
        val modelId = settings.modelId ?: return emptySet()
        val first = fieldNames(modelId).firstOrNull() ?: return emptySet()
        return FieldTemplate.markersIn(settings.fields[first].orEmpty())
    }

    /** Existing notes relevant to the add action, including informational matches in other decks. */
    suspend fun duplicateLookup(
        language: Language,
        values: Map<String, String>,
        alternatePronunciation: Map<String, String> = emptyMap(),
    ): DuplicateLookup {
        val settings = settings(language)
        if (!settings.configured || !settings.duplicateCheck || anki.availability() != AnkiAvailability.READY) {
            return DuplicateLookup.NONE
        }
        val existing = duplicatesOrNull(settings, values, alternatePronunciation)
            ?: return DuplicateLookup.FAILED
        if (existing.isEmpty()) return DuplicateLookup.NONE
        val collection = settings.duplicateScope == DuplicateScope.COLLECTION
        if (settings.duplicateBehavior == DuplicateBehavior.OVERWRITE) {
            val decks = if (settings.duplicateScope == DuplicateScope.DECK_ROOT) {
                anki.decks().ifEmpty { return DuplicateLookup.FAILED }
            } else {
                null
            }
            val target = resolveUpdateTarget(settings, existing, decks)
            if (target != null) return DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, listOf(target.id))
            if (!settings.deckOnlyCollection || existing.any { settings.deckId in it.deckIds }) return DuplicateLookup.NONE
            return DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, existing.map(ExistingNote::id))
        }
        val checkOtherDeck = collection && (settings.duplicateScopeDeckOnly || settings.duplicateBehavior == DuplicateBehavior.NEW)
        val inScope = if (checkOtherDeck) existing.filter { settings.deckId in it.deckIds } else existing
        val matches = if (settings.duplicateBehavior == DuplicateBehavior.NEW && inScope.isNotEmpty()) existing else inScope
        return if (matches.isEmpty()) {
            DuplicateLookup(DuplicateMatchKind.OTHER_DECK_ONLY, existing.map(ExistingNote::id))
        } else {
            DuplicateLookup(DuplicateMatchKind.IN_TARGET_DECK, matches.map(ExistingNote::id))
        }
    }

    /** Matches that participate in the configured duplicate action. */
    suspend fun duplicateIds(language: Language, values: Map<String, String>): List<Long> =
        duplicateLookup(language, values).takeIf { it.kind == DuplicateMatchKind.IN_TARGET_DECK }?.noteIds.orEmpty()

    private val AnkiSettings.deckOnlyCollection: Boolean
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
        val settings = target.settings
        if (!settings.configured || !settings.duplicateCheck || settings.duplicateBehavior != DuplicateBehavior.OVERWRITE) {
            return false
        }
        val existing = duplicatesOrNull(settings, values, alternatePronunciation) ?: return false
        val decks = if (settings.duplicateScope == DuplicateScope.DECK_ROOT) {
            anki.decks().ifEmpty { return false }
        } else {
            null
        }
        val target = resolveUpdateTarget(settings, existing, decks) ?: return false
        val modelId = settings.modelId ?: return false
        val names = fieldNames(modelId)
        val audioFieldIndices = names.mapIndexedNotNull { index, name ->
            val template = settings.fields[name].orEmpty()
            if (FieldTemplate.SENTENCE_AUDIO in FieldTemplate.markersIn(template)) index else null
        }
        if (audioFieldIndices.isEmpty()) return false
        return audioFieldIndices.all { index ->
            val name = names[index]
            val mode = settings.overwriteModes[name] ?: OverwriteMode.COALESCE
            val existingValue = target.fields.getOrElse(index) { "" }
            mode == OverwriteMode.SKIP || (mode == OverwriteMode.COALESCE && existingValue.isNotEmpty())
        }
    }

    /** Picks the existing note that [DuplicateBehavior.OVERWRITE] would update, or null if a new note would be added. */
    private suspend fun resolveUpdateTarget(
        settings: AnkiSettings,
        existing: List<ExistingNote>,
        decks: List<AnkiDeck>? = null,
    ): ExistingNote? {
        val modelId = settings.modelId ?: return null
        val deckId = settings.deckId ?: return null
        val matchingModelNotes = existing.filter { it.modelId == modelId }
        val targetDecks = targetDeckIds(settings, deckId, decks)
        val inDeckNote = matchingModelNotes.filter { note -> note.deckIds.any { it in targetDecks } }
            .maxByOrNull { it.id }
        return when {
            inDeckNote != null -> inDeckNote
            settings.duplicateScope == DuplicateScope.COLLECTION && !settings.duplicateScopeDeckOnly ->
                matchingModelNotes.maxByOrNull { it.id }
            else -> null
        }
    }

    /**
     * Adds a note with [language]'s settings (deck, note type, templates).
     *
     * @param force add a new note even if the settings prevent duplicates.
     */
    suspend fun add(language: Language, request: NoteRequest, force: Boolean = false): AddResult =
        add(freezeTarget(language), request, force)

    /** [onWriteAttempt] runs on the caller's dispatcher immediately before a collection mutation attempt. */
    suspend fun add(target: NoteTarget, request: NoteRequest, force: Boolean = false, onWriteAttempt: () -> Unit = {}): AddResult {
        return when (val prepared = prepare(target, request, force)) {
            is NotePreparationResult.Ready -> write(prepared.note, onWriteAttempt = onWriteAttempt)
            is NotePreparationResult.Stopped -> prepared.result
            is NotePreparationResult.MediaFailed -> AddResult.Failed("Failed to transfer note media to Anki")
        }
    }

    /** Transfers media and renders a note without attempting a collection mutation. */
    suspend fun prepare(target: NoteTarget, request: NoteRequest, force: Boolean = false): NotePreparationResult =
        preparation(target, request, force).prepare()

    /** Retains successful media copies across safe pre-note retries for these frozen inputs. */
    fun preparation(target: NoteTarget, request: NoteRequest, force: Boolean = false): NotePreparation =
        NotePreparation(this, target, request.copy(values = request.values.toMap()), force)

    internal suspend fun prepare(preparation: NotePreparation, sentenceAudio: SentenceAudioAttachment): NotePreparationResult {
        val target = preparation.target
        val request = preparation.request.copy(sentenceAudio = sentenceAudio)
        val force = preparation.force
        currentCoroutineContext().ensureActive()
        if (!isCurrent(target)) return NotePreparationResult.Stopped(AddResult.ConfigurationChanged)
        val availability = anki.availability()
        if (availability != AnkiAvailability.READY) return NotePreparationResult.Stopped(AddResult.Unavailable(availability))
        val settings = target.settings
        val modelId = settings.modelId
        val deckId = settings.deckId
        if (!settings.configured || modelId == null || deckId == null) return NotePreparationResult.Stopped(AddResult.NotConfigured)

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
            if (settings.fields.keys != names.toSet()) {
                return NotePreparationResult.Stopped(AddResult.NotConfigured)
            }
            val decks = anki.decks()
            if (decks.isEmpty()) {
                return NotePreparationResult.Stopped(AddResult.Failed("AnkiDroid did not answer"))
            }
            if (decks.none { it.id == deckId }) {
                return NotePreparationResult.Stopped(AddResult.NotConfigured)
            }
            val existing = if (settings.duplicateCheck && !force && settings.duplicateBehavior != DuplicateBehavior.NEW) {
                duplicatesOrNull(settings, request.values, request.alternatePronunciation)
                    ?: return NotePreparationResult.Stopped(AddResult.DuplicateCheckFailed)
            } else {
                emptyList()
            }
            if (existing.isNotEmpty() && settings.duplicateBehavior == DuplicateBehavior.PREVENT) {
                val blocked = if (settings.deckOnlyCollection) existing.filter { deckId in it.deckIds } else existing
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
            // Known markers without a value (no sentence, no audio, a dictionary without an entry for this term)
            // must not leak into the card as literal text.
            for (marker in used) {
                if (FieldTemplate.isKnown(marker)) values.putIfAbsent(marker, "")
            }

            val fields = names.map { name -> FieldTemplate.render(settings.fields[name].orEmpty(), values) }
            val tags = settings.tags.split(' ', ',').filter { it.isNotBlank() }.toSet()
            val targetNote = if (settings.duplicateBehavior == DuplicateBehavior.OVERWRITE) {
                resolveUpdateTarget(settings, existing, decks)
            } else {
                null
            }

            var keptSentenceFields = false
            val output = if (targetNote != null) {
                names.mapIndexed { index, name ->
                    val template = settings.fields[name].orEmpty()
                    val markers = FieldTemplate.markersIn(template)
                    val existingValue = targetNote.fields.getOrElse(index) { "" }
                    // Without audio update: preserve existing non-empty sentence-audio field(s) rather than writing an empty Replace value.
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
                        val mode = settings.overwriteModes[name] ?: OverwriteMode.COALESCE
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
        return runCatching {
            if (!isCurrent(note.target)) return AddResult.ConfigurationChanged
            val availability = anki.availability()
            if (availability != AnkiAvailability.READY) return AddResult.Unavailable(availability)
            val settings = note.target.settings
            val model = checkNotNull(settings.modelId)
            val deck = checkNotNull(settings.deckId)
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
        // All attachments have already been transferred. This task only owns the submitted fields and tags.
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
            settingsRepository.rememberSavedNote(id)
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

    private suspend fun targetDeckIds(settings: AnkiSettings, deckId: Long, knownDecks: List<AnkiDeck>?): Set<Long> {
        if (settings.duplicateScope != DuplicateScope.DECK_ROOT) return setOf(deckId)
        val decks = knownDecks ?: anki.decks()
        val deckName = decks.firstOrNull { it.id == deckId }?.name ?: return setOf(deckId)
        val root = deckName.substringBefore(DECK_SEPARATOR)
        return decks.filter { it.name == root || it.name.startsWith(root + DECK_SEPARATOR) }.mapTo(mutableSetOf()) { it.id }
    }

    private suspend fun duplicatesOrNull(
        settings: AnkiSettings,
        values: Map<String, String>,
        alternatePronunciation: Map<String, String>,
    ): List<ExistingNote>? {
        val modelId = settings.modelId ?: return emptyList()
        val deckId = settings.deckId ?: return emptyList()
        val firstFieldName = fieldNames(modelId).firstOrNull() ?: return null
        val template = settings.fields[firstFieldName].orEmpty()
        // As when adding: a known marker without a value is empty, not a literal "{marker}" to search for.
        val missing = FieldTemplate.markersIn(template).filter { FieldTemplate.isKnown(it) && it !in values }
        val filled = values + missing.associateWith { "" }
        val keys = setOf(
            FieldTemplate.render(template, filled),
            FieldTemplate.render(template, filled + alternatePronunciation),
        ).filter(String::isNotBlank)
        if (keys.isEmpty()) return emptyList()
        val models = if (settings.duplicateAllModels) anki.models().map { it.id } else listOf(modelId)
        if (models.isEmpty()) return null
        val found = mutableListOf<ExistingNote>()
        for (key in keys) {
            val matches = anki.findDuplicatesOrNull(key, models, settings.duplicateScope, deckId) ?: return null
            found += matches
        }
        return found.distinctBy(ExistingNote::id)
    }

    private suspend fun fieldNames(modelId: Long): List<String> =
        synchronized(fieldCache) { fieldCache[modelId] } ?: anki.fields(modelId).also { fields ->
            // A missing note type is asked again next time: the user may be fixing the settings right now.
            if (fields.isNotEmpty()) synchronized(fieldCache) { fieldCache[modelId] = fields }
        }

    /** Forgets cached note type fields, e.g. after the user edited the note type. */
    fun invalidate() {
        synchronized(fieldCache) { fieldCache.clear() }
    }

    companion object {
        const val DECK_SEPARATOR = "::"
    }
}

enum class DuplicateMatchKind { NONE, IN_TARGET_DECK, OTHER_DECK_ONLY, CHECK_FAILED }

data class DuplicateLookup(val kind: DuplicateMatchKind, val noteIds: List<Long>) {
    companion object {
        val NONE = DuplicateLookup(DuplicateMatchKind.NONE, emptyList())
        val FAILED = DuplicateLookup(DuplicateMatchKind.CHECK_FAILED, emptyList())
    }
}
