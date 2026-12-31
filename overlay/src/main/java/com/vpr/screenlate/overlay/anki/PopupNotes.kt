package com.vpr.screenlate.overlay.anki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.vpr.screenlate.core.anki.AddResult
import com.vpr.screenlate.core.anki.AnkiAvailability
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.R as CoreAnkiR
import com.vpr.screenlate.core.anki.NotePreparation
import com.vpr.screenlate.core.anki.NoteRequest
import com.vpr.screenlate.core.anki.NoteTarget
import com.vpr.screenlate.core.anki.NoteWriteDeadline
import com.vpr.screenlate.core.anki.NotePreparationResult
import com.vpr.screenlate.core.anki.SentenceAudioAttachment
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.naminori.NaminoriError
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.core.anki.audio.AudioCandidate
import com.vpr.screenlate.core.anki.audio.AudioClip
import com.vpr.screenlate.core.anki.audio.AudioError
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioLookupFailure
import com.vpr.screenlate.core.anki.audio.PronunciationLookup
import com.vpr.screenlate.core.common.network.LocalNetwork
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.anki.audio.OfflineAudioOrdering
import com.vpr.screenlate.core.anki.audio.Pronunciation
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.label
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.anki.settings.DuplicateBehavior
import com.vpr.screenlate.core.anki.DuplicateLookup
import com.vpr.screenlate.core.anki.DuplicateMatchKind
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.translate.TranslationService
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.media.AudioContextId
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.media.SentenceRecorder
import com.vpr.screenlate.core.common.language.AudioRegion
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.ocr.TextPosition
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.translate.PopupTranslationSession
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.overlay.ui.CropEditor
import com.vpr.screenlate.overlay.ui.FloatingCaptureBar
import com.vpr.screenlate.overlay.web.LookupPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import com.vpr.screenlate.core.common.redacted

/**
 * Where the looked-up word came from: its sentence and an owned source image.
 *
 * @property image pinned for the note, which closes it when done.
 * @property focus the word's paragraph in source-image coordinates, the initial crop frame.
 * @property documentTitle name of the app the word was found in, or the word "Camera" for a photo, for `{document-title}`.
 */
data class NoteContext(
    val sentence: Sentence?,
    val image: NoteImage?,
    val focus: Box? = null,
    val documentTitle: String = "",
    val audioContextId: AudioContextId? = null,
)

/** The entry of [term] among the shown [terms]: [index] while it is still there, else where it moved; null when gone. */
internal fun entryOf(terms: List<Pair<String, String>>, index: Int, term: Pair<String, String>): Int? =
    if (terms.getOrNull(index) == term) index else terms.indexOf(term).takeIf { it >= 0 }

/**
 * The extension for the copy of a dictionary media file handed to AnkiDroid: the file name's own (a dot in a folder
 * name does not count), png when there is none.
 */
internal fun mediaExtension(path: String): String =
    path.substringAfterLast('/').substringAfterLast('.', "")
        .takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
        ?.lowercase()
        ?: "png"

/** The longest side a WebP image may have. */
internal const val WEBP_MAX_SIDE = 16383

/** [width] × [height] scaled down in proportion until neither side exceeds [WEBP_MAX_SIDE]; unchanged when it fits. */
internal fun webpSize(width: Int, height: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= WEBP_MAX_SIDE) return width to height
    fun scaled(side: Int) = (side.toLong() * WEBP_MAX_SIDE / longest).toInt().coerceAtLeast(1)
    return scaled(width) to scaled(height)
}

/** Where a word came from, taken when its ➕ is pressed, so a view shown later does not change the note. */
fun interface NoteSource {
    /** The provider keeps the captured source identity; [screenshot] lazily asks for its picture after choice. */
    suspend fun context(screenshot: Boolean): NoteContext
    /** As [context], optionally skipping [NoteContext.documentTitle] when the note template does not use `{document-title}`. */
    suspend fun context(screenshot: Boolean, includeDocumentTitle: Boolean): NoteContext = context(screenshot)
    /** Fast path for sentence-only checks (e.g. duplicate detection) without resolving image or document title. */
    suspend fun sentence(): Sentence? = context(false, includeDocumentTitle = false).sentence
    /** Reserve the original audio session synchronously with Prepare, before waiting for attachment choice. */
    fun retainAudio(): SentenceRecorder.ContextLease? = null
}

/**
 * Host hooks used by [PopupNotes] for deferred screenshots, Google Images search, gallery picker,
 * and clipboard image reading.
 */
interface NoteImageHost {
    /** Enters or exits deferred capture mode (hides bubble & popup while keeping pending note alive). */
    fun setDeferredCaptureActive(active: Boolean)
    /** Opens Google Images for [word] in the browser without docking or cancelling the pending note. */
    fun openImageSearch(word: String, language: Language)
    /** Shows the draggable floating capture bar and suspends until the user picks an action. */
    suspend fun awaitFloatingBarAction(word: String, hasOriginal: Boolean): FloatingCaptureBar.Action
    /** Captures a fresh screenshot of the current screen, hiding the floating bar briefly. */
    suspend fun captureDeferredScreen(): NoteImage?
    /** Opens the system image picker and returns the chosen image, or null if cancelled. */
    suspend fun pickFromGallery(): NoteImage?
    /** Reads and validates an image from the system clipboard. */
    suspend fun readFromClipboard(): ClipboardImageResult
    /** Dismisses any active floating bar immediately. */
    fun dismissFloatingBar()
}

/**
 * The ➕/📖 and 🔊 buttons of a [LookupPage]: duplicate marks, adding notes to AnkiDroid, opening added notes,
 * playing and auto-playing audio, and the clip menu.
 *
 * Words added during one scan remember their notes until [onClosed], so their button opens the note instead of
 * adding it again.
 *
 * @param isShowing whether the lookup view is visible for audio playback and feedback.
 * @param noteSource called when ➕ is pressed; describes where the shown word came from.
 * @param translation fills `{sentence-translation}`.
 * @param onAnkiOpened called after a note was opened in AnkiDroid, e.g. to dock the bubble.
 * @param onNoteAdded called after ➕ added or updated a note for the word the popup still shows.
 * @param onOpenAnkiSettings shows Screenlate's Anki settings, where a broken setup is explained.
 */
class PopupNotes(
    private val context: Context,
    private val scope: CoroutineScope,
    private val page: LookupPage,
    private val anki: AnkiDroid,
    private val notes: AnkiNotes,
    private val audio: AudioFinder,
    private val audioSettings: AudioSettingsRepository,
    private val player: AudioPlayer,
    private val lookup: DictionaryLookup,
    /** The open scan's language. */
    private val language: () -> Language,
    private val isShowing: () -> Boolean,
    private val noteSource: () -> NoteSource,
    private val translation: SentenceTranslation,
    private val cropEditor: CropEditor?,
    private val imageHost: NoteImageHost? = null,
    private val cropAreaSettings: CropAreaRepository? = null,
    private val audioEditor: AudioEditorController? = null,
    private val recordingSettings: RecordingSettingsRepository? = null,
    private val isOffline: () -> Boolean = { false },
    private val currentAudioContext: () -> AudioContextId? = { null },
    private val currentNoteSourceId: (() -> String?)? = null,
    private val onPreparationRetired: () -> Unit = {},
    private val onAnkiOpened: () -> Unit,
    private val onNoteAdded: () -> Unit,
    private val onOpenAnkiSettings: () -> Unit,
) : LookupPage.NoteActions {
    private val json = Json { ignoreUnknownKeys = true }
    private var duplicateJob: Job? = null
    private var actionsJob: Job? = null
    private var actionsRevision = 0L
    private var configRevision = 0L
    private var viewRevision = 0L
    private val statusCache = AnkiStatusCache(ANKI_STATUS_TTL_MS)
    private var lastAutoPlayed: Pair<String, String>? = null
    private var autoPlayJob: Job? = null
    private var pendingAutoPlay: Pair<String, String>? = null
    private val audioMenu = PopupAudioMenu(scope, ::loadAudioMenu, page::showAudioMenu)
    private var audioToast: Toast? = null
    private val audioPlayback = PopupAudioPlayback(scope, isShowing, ::currentTerms, player::play, ::setAudioFailure)

    private val scanNotes = ScanNotes()

    /** Notes that the 📖 buttons of the current view open, by entry index. */
    private val openableNotes = mutableMapOf<Int, List<Long>>()

    /** Entries that exist in Naminori or were added to Naminori in this scan, by entry index. */
    private val naminoriOpenable = mutableSetOf<Int>()

    /** `(expression, reading)` sequence last passed to [onResultsShown], to preserve [openableNotes] on refined redraws. */
    private var lastShownTerms: List<Pair<String, String>>? = null

    private val pendingNote = PendingNoteController(scope)
    val retainsContext: Boolean get() = pendingNote.retainsContext
    internal val pendingToken: PendingNoteController.Token? get() = pendingNote.token
    val canFinish: Boolean get() = audioEditor?.canFinish == true || cropEditor?.canConfirm == true

    internal fun finishForScan(token: PendingNoteController.Token, scan: () -> Unit): Boolean {
        if (!pendingNote.finishThen(token, scan)) return false
        if (audioEditor?.requestSave() != true) cropEditor?.confirm()
        return true
    }

    internal fun cancelForScan(token: PendingNoteController.Token, scan: () -> Unit): Boolean {
        if (pendingNote.cancelThen(token, scan)) return true
        if (pendingNote.token !== token) return false
        pendingNote.finishThen(token, scan)
        toast(context.getString(R.string.audio_scan_write_in_progress))
        return true
    }

    internal fun keepEditing(token: PendingNoteController.Token) = pendingNote.keepEditing(token)

    /** Cancels an active attachment editor if the host popup closed unexpectedly (e.g. renderer crash). */
    fun onPopupForceClosed() {
        if (audioEditor?.isActive == true) {
            audioEditor.cancelActive()
            pendingNote.cancel()
        } else if (pendingNote.retainsContext) {
            imageHost?.dismissFloatingBar()
            cropEditor?.cancel()
            pendingNote.contextEnded()
        }
    }

    fun onActiveLanguageChanged(language: Language) {
        if (pendingNote.cancelForLanguage(language)) toast(context.getString(R.string.anki_operation_settings_changed))
    }

    fun onActiveProfileChanged(changedLanguage: Language) {
        if (pendingNote.cancelForProfileChange()) toast(context.getString(R.string.anki_operation_settings_changed))
        if (changedLanguage != language()) return
        refreshVisibleNoteState()
    }

    fun onOfflineModeChanged() {
        refreshVisibleNoteState()
    }

    private fun refreshVisibleNoteState() {
        configRevision++
        actionsJob?.cancel()
        actionsJob = null
        duplicateJob?.cancel()
        statusCache.clear()
        if (!isShowing() || page.noteActions !== this) return
        openableNotes.clear()
        naminoriOpenable.clear()
        val startView = viewRevision
        val rev = ++actionsRevision
        actionsJob = scope.launch {
            if (!refreshActionsInternal(rev, configRevision)) return@launch
            if (rev != actionsRevision || startView != viewRevision || !isShowing() || page.noteActions !== this@PopupNotes) {
                return@launch
            }
            val terms = currentTerms()
            if (rev == actionsRevision && startView == viewRevision &&
                isShowing() && page.noteActions === this@PopupNotes && !terms.isNullOrEmpty()
            ) {
                duplicateJob?.cancel()
                duplicateJob = scope.launch { markNotes() }
            }
        }
    }

    /** The clip chosen for each term; the choice goes into `{audio}`. */
    private val chosenClips = mutableMapOf<Pair<String, String>, AudioClip>()
    private var lastNoteConfig: JsonObject? = null
    private var renderedNoteTarget: RenderedNoteTarget? = null

    private data class RenderedNoteTarget(
        val revision: String,
        val target: NoteTarget,
    )

    /** Transient manual translation choices and cache for this popup session. */
    val translationSession = PopupTranslationSession()

    init {
        page.noteActions = this
    }

    private data class AnkiStatusKey(
        val language: Language,
        val profile: FlashcardProfile?,
        val tokenVersion: Long,
        val tokenInvalid: Boolean,
        val deckMissing: Boolean,
        val offline: Boolean,
    )

    private suspend fun statusKey(language: Language, activeProfile: FlashcardProfile?): AnkiStatusKey = AnkiStatusKey(
        language = language,
        profile = activeProfile,
        tokenVersion = notes.naminoriTokenVersion.value,
        tokenInvalid = notes.naminoriTokenInvalid,
        deckMissing = notes.naminoriDeckMissing,
        offline = withContext(Dispatchers.IO) { isOffline() },
    )

    /** Shows or hides the entry buttons according to the current settings. Call before showing results. */
    suspend fun refreshActions() {
        actionsJob?.cancel()
        actionsJob = null
        val rev = ++actionsRevision
        while (rev == actionsRevision) {
            val startConfig = configRevision
            if (refreshActionsInternal(rev, startConfig)) return
            if (rev != actionsRevision || startConfig == configRevision) return
        }
    }

    private suspend fun refreshActionsInternal(revision: Long, startConfig: Long): Boolean {
        fun stale() = revision != actionsRevision || startConfig != configRevision
        val currentLang = language()
        val langSettings = notes.languageSettings(currentLang)
        val activeProfile = langSettings.activeProfile
        val flags = activeProfileNoteFlags(activeProfile)
        val key = statusKey(currentLang, activeProfile)
        val target = activeProfile?.let { notes.freezeTarget(currentLang, it, key.offline) }
        val status = ankiStatus(key)
        if (stale()) return false
        val ankiReady = status == AnkiStatus.Ready
        val isNaminori = activeProfile?.kind == FlashcardProfileKind.NAMINORI
        val currentAudio = audioSettings.current(currentLang)
        if (stale()) return false
        val audioEnabled = currentAudio.wordSources().isNotEmpty()
        val problem = (status as? AnkiStatus.Broken)?.problem?.let { context.getString(it.message) }
        val regions = AudioRegion.ordered(currentAudio.regions, currentLang.support.audioRegions)
        val markers = if (ankiReady) target?.markers.orEmpty() else emptySet()
        if (!page.embedded) {
            val modes = lookup.frequencyModes()
            val sort = lookup.sortFrequencyMode(currentLang)
            if (stale()) return false
            page.setFrequencyConfig(modes, sort)
        }
        if (stale()) return false
        val offerPictureSetup = ankiReady && if (isNaminori) {
            !activeProfile.naminori.includeScreenshot
        } else {
            "screenshot" !in markers
        }
        val offerAudioSetup = ankiReady && Build.VERSION.SDK_INT >= 29 && if (isNaminori) {
            !activeProfile.naminori.includeSentenceAudio
        } else {
            FieldTemplate.SENTENCE_AUDIO !in markers
        }
        val rendered = target?.takeIf { ankiReady }?.let { RenderedNoteTarget(revision.toString(), it) }
        val config = buildJsonObject {
            put("revision", rendered?.let { JsonPrimitive(it.revision) } ?: JsonNull)
            put("markers", if (ankiReady) buildJsonArray { markers.forEach { add(JsonPrimitive(it)) } } else JsonNull)
            put("regions", buildJsonArray {
                regions.forEach { region ->
                    add(buildJsonObject {
                        put("id", region.id)
                        put("codes", buildJsonArray { region.codes.forEach { add(JsonPrimitive(it)) } })
                    })
                }
            })
            put("screenshotByDefault", JsonPrimitive(flags.screenshotByDefault))
            put("pronunciationColorsInAnki", JsonPrimitive(flags.pronunciationColorsInAnki))
            val hasAudio = Build.VERSION.SDK_INT >= 29 && currentAudioContext() != null
            put("editorByDefault", JsonPrimitive(recordingSettings?.cachedSettings?.defaultEditor ?: false))
            put("offerPictureFieldSetup", JsonPrimitive(offerPictureSetup))
            put("offerAudioFieldSetup", JsonPrimitive(offerAudioSetup))
            put("sentenceAudioEligible", JsonPrimitive(ankiReady && FieldTemplate.SENTENCE_AUDIO in markers && hasAudio))
            put("targetKind", JsonPrimitive(if (isNaminori) "naminori" else "anki"))
            put("naminoriDeckName", JsonPrimitive(activeProfile?.naminori?.deckName.orEmpty()))
        }
        renderedNoteTarget = rendered
        lastNoteConfig = config
        page.setNoteConfig(config)
        page.setActions(anki = ankiReady, audio = audioEnabled, ankiProblem = problem)
        return true
    }

    /** The Anki setup is checked against AnkiDroid at most every few seconds, not for every word. */
    private suspend fun ankiStatus(key: AnkiStatusKey): AnkiStatus = statusCache.get(key.language, key) { language ->
        key.profile?.let { notes.profileStatus(language, it) } ?: AnkiStatus.NotConfigured
    }

    /** Called after a view with results is shown: schedules the duplicate check and auto-play. */
    fun onResultsShown(results: List<LookupResult>, position: TextPosition? = null) {
        viewRevision++
        val terms = results.map { it.term.expression to it.term.reading }
        val firstTerm = terms.firstOrNull()
        audioPlayback.onResultsShown(results, position)
        if (terms != lastShownTerms) {
            openableNotes.clear()
            naminoriOpenable.clear()
        }
        lastShownTerms = terms
        duplicateJob?.cancel()
        val delayMs = if (notes.cachedActiveProfile(language())?.kind == FlashcardProfileKind.NAMINORI) {
            NAMINORI_STATUS_DELAY_MS
        } else {
            DUPLICATE_CHECK_DELAY_MS
        }
        duplicateJob = scope.launch {
            delay(delayMs)
            markNotes()
        }
        // Auto-play waits until the aim rests on a word, so words passed on the way stay silent.
        autoPlayJob?.cancel()
        pendingAutoPlay = firstTerm?.takeIf { it != lastAutoPlayed }
        if (pendingAutoPlay != null) {
            autoPlayJob = scope.launch {
                delay(AUTO_PLAY_DELAY_MS)
                autoPlayNow()
            }
        }
    }

    /** The earlier view is back: its entries are marked again, without auto-play. */
    override fun onViewRestored() {
        onResultsHidden()
        lastShownTerms = null
        openableNotes.clear()
        naminoriOpenable.clear()
        duplicateJob = scope.launch { markNotes() }
    }

    /** The popup went away without closing the scan, e.g. the aim moved to text without results. */
    fun onResultsHidden() {
        viewRevision++
        duplicateJob?.cancel()
        cancelPendingAudio()
    }

    /** The dictionary may remain hosted while the audio editor replaces it. */
    fun cancelPendingAudio() {
        autoPlayJob?.cancel()
        audioMenu.clear()
        audioPlayback.onResultsHidden()
        pendingAutoPlay = null
    }

    /** The finger was lifted: a pending auto-play starts without waiting. */
    fun onAimSettled() {
        if (pendingAutoPlay == null) return
        autoPlayJob?.cancel()
        autoPlayJob = scope.launch { autoPlayNow() }
    }

    private suspend fun autoPlayNow() {
        val term = pendingAutoPlay ?: return
        pendingAutoPlay = null
        lastAutoPlayed = term
        if (audioSettings.current(language()).autoPlay) play(term.first, term.second)
    }

    /**
     * The scan ended (bubble docked, screen rotated or left): forget notes added and clips chosen during it. An open
     * crop editor closes as if cancelled, so its note is not added.
     */
    fun onClosed() {
        pendingNote.contextEnded()
        imageHost?.dismissFloatingBar()
        cropEditor?.cancel()
        actionsRevision++
        actionsJob?.cancel()
        actionsJob = null
        renderedNoteTarget = null
        onResultsHidden()
        statusCache.clear()
        lastAutoPlayed = null
        lastShownTerms = null
        scanNotes.close()
        openableNotes.clear()
        naminoriOpenable.clear()
        chosenClips.clear()
        translationSession.clear()
    }

    /** Re-evaluates duplicate marks after the active view's sentence was edited. */
    fun onSentenceChanged() {
        viewRevision++
        duplicateJob?.cancel()
        if (!isShowing()) return
        duplicateJob = scope.launch { markNotes() }
    }

    /** Words added during this scan get 📖; duplicates get 📖 or a mark, depending on the duplicate behavior. */
    private suspend fun markNotes() {
        val currentLang = language()
        val langSettings = notes.languageSettings(currentLang)
        val activeProfile = langSettings.activeProfile
        val flags = activeProfileNoteFlags(activeProfile)
        val activeProfileId = activeProfile?.id.orEmpty()
        if (ankiStatus(statusKey(currentLang, activeProfile)) != AnkiStatus.Ready) return
        val terms = currentTerms() ?: return
        openableNotes.clear()
        naminoriOpenable.clear()
        val markers = notes.duplicateCheckMarkers(currentLang)
        val firstFieldUsesSentence = markers.any { it in SENTENCE_DUPLICATE_MARKERS }
        val currentSentence = if (firstFieldUsesSentence) {
            runCatchingNonCancel { noteSource().sentence() }.getOrNull()
        } else {
            null
        }
        val scanSentenceKey = duplicateSentenceScope(markers, currentSentence)
        val known = mutableMapOf<Int, String>()
        val isNaminori = activeProfile?.kind == FlashcardProfileKind.NAMINORI
        terms.forEachIndexed { index, term ->
            scanNotes[term, scanSentenceKey, activeProfileId]?.let { ids ->
                openableNotes[index] = ids
                known[index] = if (isNaminori) "duplicate_naminori_exists" else "added"
                if (isNaminori) naminoriOpenable += index
            }
        }
        if (known.isNotEmpty()) page.setNoteStates(known, keepPreparing = true)
        if (!flags.duplicateCheck) {
            val cleared = terms.indices.filter { it !in known }.associateWith { "" }
            if (cleared.isNotEmpty()) page.setNoteStates(cleared, keepPreparing = true)
            return
        }
        // Do not fire implicit network translation calls for duplicate badges when the first field uses {sentence-translation}.
        val translationCheck = cachedTranslationForDuplicateCheck(markers, currentSentence, translationSession::getTranslation)
        if (translationCheck.skipDuplicateCheck) {
            val cleared = terms.indices.filter { it !in known }.associateWith { "" }
            if (cleared.isNotEmpty()) page.setNoteStates(cleared, keepPreparing = true)
            return
        }
        val cachedTranslation = translationCheck.cachedTranslation
        val entries = evaluateJson<List<DuplicateDataDto>>(
            "Popup.allNoteData(${Json.encodeToString(markers.toList())}, true)",
        ).orEmpty()
        val needsFurigana = "sentence-furigana" in markers || "sentence-furigana-plain" in markers
        val sentence = if (needsFurigana) {
            runCatchingNonCancel {
                currentSentence?.let { sentenceFurigana(it.text, currentLang, flags.pronunciationColorsInAnki) }
            }.getOrNull()
        } else {
            null
        }
        fun isAlreadyAdded(index: Int): Boolean =
            index in known || terms.getOrNull(index)?.let { scanNotes[it, scanSentenceKey, activeProfileId] != null } == true
        val checking = entries.indices.filterNot(::isAlreadyAdded).associateWith { "duplicate_checking" }
        if (checking.isNotEmpty()) page.setNoteStates(checking, keepPreparing = true)

        if (isNaminori) {
            val uncheckedIndices = entries.indices.filterNot(::isAlreadyAdded)
            if (uncheckedIndices.isEmpty()) return
            val entryValues = uncheckedIndices.map { index ->
                entries[index].values.toMutableMap().also { values ->
                    putSentenceValues(currentSentence, values)
                    cachedTranslation?.let { values[FieldTemplate.SENTENCE_TRANSLATION] = escapeHtml(it) }
                    sentence?.putInto(values, mutableMapOf())
                }
            }
            val lookups = try {
                notes.checkNaminoriDuplicates(currentLang, entryValues)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Naminori duplicate check failed", e.redacted())
                List(uncheckedIndices.size) { DuplicateLookup.FAILED }
            }
            val updates = mutableMapOf<Int, String>()
            uncheckedIndices.forEachIndexed { pos, index ->
                if (isAlreadyAdded(index)) return@forEachIndexed
                val lookup = lookups.getOrElse(pos) { DuplicateLookup.FAILED }
                when (lookup.kind) {
                    DuplicateMatchKind.CHECK_FAILED -> naminoriOpenable.remove(index)
                    DuplicateMatchKind.NAMINORI_EXISTS,
                    DuplicateMatchKind.OTHER_DECK_ONLY,
                    -> naminoriOpenable += index
                    DuplicateMatchKind.IN_TARGET_DECK,
                    DuplicateMatchKind.NONE,
                    -> naminoriOpenable.remove(index)
                }
                updates[index] = naminoriDuplicateUiState(lookup.kind)
            }
            if (updates.isNotEmpty()) page.setNoteStates(updates, keepPreparing = true)
            return
        }

        entries.forEachIndexed { index, entry ->
            if (isAlreadyAdded(index)) return@forEachIndexed
            val lookup = try {
                val values = entry.values.toMutableMap()
                val alternate = entry.alternatePronunciation.toMutableMap()
                putSentenceValues(currentSentence, values)
                cachedTranslation?.let { values[FieldTemplate.SENTENCE_TRANSLATION] = escapeHtml(it) }
                sentence?.putInto(values, alternate)
                notes.duplicateLookup(currentLang, values, alternate)
            } catch (e: CancellationException) {
                // The view changed: its marks must not reach the next one.
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Duplicate check failed", e.redacted())
                DuplicateLookup.FAILED
            }
            if (isAlreadyAdded(index)) return@forEachIndexed
            if (lookup.kind == DuplicateMatchKind.CHECK_FAILED) {
                openableNotes.remove(index)
                page.setNoteStates(mapOf(index to "duplicate_error"), keepPreparing = true)
                return@forEachIndexed
            }
            val ids = lookup.noteIds
            if (ids.isEmpty()) {
                openableNotes.remove(index)
                page.setNoteStates(mapOf(index to ""), keepPreparing = true)
                return@forEachIndexed
            }
            openableNotes[index] = ids
            val state = if (lookup.kind == DuplicateMatchKind.OTHER_DECK_ONLY) "duplicate_other_deck" else when (flags.duplicateBehavior) {
                DuplicateBehavior.PREVENT -> "open"
                DuplicateBehavior.NEW -> "duplicate_new"
                DuplicateBehavior.OVERWRITE -> "duplicate_overwrite"
            }
            page.setNoteStates(mapOf(index to state), keepPreparing = true)
        }
    }

    private suspend fun currentTerms(): List<Pair<String, String>>? =
        evaluateJson<List<List<String>>>("Popup.terms()")
            ?.map { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }

    /** WebView encodes the returned JavaScript value as JSON. */
    private suspend inline fun <reified T> evaluateJson(script: String): T? {
        val raw = page.evaluate(script) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }.getOrNull()
    }

    override fun onCommitPreparedNote(request: String, withScreenshot: Boolean, force: Boolean, audio: Int) {
        if (audio !in -1..1) return
        pendingNote.choose(request, PendingNoteController.Attachments(withScreenshot, force, when (audio) {
            0 -> false
            1 -> true
            else -> null
        }))
    }

    override fun onDismissPreparedNote(request: String) { pendingNote.dismiss(request) }

    private fun renderedTargetFor(configRevision: String): RenderedNoteTarget? =
        renderedNoteTarget?.takeIf { it.revision == configRevision && it.target.language == language() }

    override fun onSaveNoteDefaults(screenshot: Int, audio: Int, configRevision: String) {
        val rendered = renderedTargetFor(configRevision) ?: return
        scope.launch {
            if (!notes.isCurrent(rendered.target) || renderedTargetFor(configRevision) != rendered) return@launch
            if (screenshot in 0..1 && !notes.setScreenshotByDefault(rendered.target, screenshot == 1)) return@launch
            if (audio in 0..1) recordingSettings?.setDefaultEditor(audio == 1)
            if (renderedTargetFor(configRevision) != rendered) return@launch
            val current = lastNoteConfig ?: return@launch
            val updated = buildJsonObject {
                current.forEach { (k, v) -> put(k, v) }
                if (screenshot in 0..1) put("screenshotByDefault", JsonPrimitive(screenshot == 1))
                if (audio in 0..1) put("editorByDefault", JsonPrimitive(audio == 1))
            }
            lastNoteConfig = updated
            page.setNoteConfig(updated)
        }
    }

    override fun onPrepareNote(
        request: String,
        index: Int,
        noteData: String,
        noteSourceId: String?,
        configRevision: String?,
    ) {
        if (request.length > 100) return
        if (currentNoteSourceId != null && (noteSourceId == null || noteSourceId != currentNoteSourceId())) {
            page.cancelNotePreparation(request)
            return
        }
        if (pendingNote.isActive || notes.isWriting) {
            page.cancelNotePreparation(request)
            onNoteWaiting()
            return
        }
        // The note keeps the language it was asked for, even if the scan closes before it is added.
        val noteLanguage = language()
        val targetAtPress = if (configRevision != null) {
            val rendered = renderedTargetFor(configRevision)
            if (rendered == null) {
                page.cancelNotePreparation(request)
                return
            }
            rendered.target
        } else {
            notes.cachedTarget(noteLanguage)
        }
        val defaultAudio = recordingSettings?.cachedSettings?.defaultEditor ?: true
        val source = noteSource()
        val scan = scanNotes.scan
        val audioLease = source.retainAudio()
        pendingNote.prepare(request, noteLanguage, onRetired = {
            try { audioLease?.close() } finally {
                if (page.noteActions === this@PopupNotes) page.cancelNotePreparation(request)
                onPreparationRetired()
            }
        }) {
            val session = NotePrepareSession(audioLease)
            val state = try {
                runPrepareNote(session, request, index, noteData, source, scan, noteLanguage, targetAtPress, defaultAudio)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Adding a note failed", e.redacted())
                toast(context.getString(R.string.anki_error, e.message ?: e.javaClass.simpleName))
                "error"
            } finally {
                cleanupPreparedNote(session)
            }
            val shown = state?.let { showState(scan, index, session.term, it, session.opens, session.sentenceScope, session.profileId) } == true
            if ((state == "added" || state == "duplicate_naminori_exists") && shown) {
                afterCompletion { if (scan == scanNotes.scan) onNoteAdded() }
            }
        }
    }

    private class NotePrepareSession(val audioLease: SentenceRecorder.ContextLease?) {
        var originalImage: NoteImage? = null
        var currentImage: NoteImage? = null
        var deferredModeEntered = false
        var picture: Bitmap? = null
        var configurationWatch: Job? = null
        var confirmedAudio: AudioEditorResult.WithAudio? = null
        var sentenceAudio: SentenceAudioAttachment = SentenceAudioAttachment.None
        var term: Pair<String, String>? = null
        var opens: List<Long>? = null
        var sentenceScope: String? = null
        var profileId: String? = null
        var screenshot: File? = null
        var clip: AudioClip? = null
        var translated: Deferred<String?>? = null
        var screenshotTask: BackgroundAttachment<File>? = null
        val createdScreenshots: MutableList<File> = java.util.Collections.synchronizedList(mutableListOf())
        var clipTask: BackgroundAttachment<AudioClip?>? = null
        var furiganaTask: BackgroundAttachment<SentenceFurigana?>? = null

        fun replaceCurrentImage(next: NoteImage?) {
            val old = currentImage
            if (old != null && old !== originalImage && old !== next) old.close()
            currentImage = next
        }

        fun enterDeferredMode(host: NoteImageHost) {
            if (!deferredModeEntered) {
                deferredModeEntered = true
                host.setDeferredCaptureActive(true)
            }
        }
    }

    private suspend fun cleanupPreparedNote(session: NotePrepareSession) {
        session.configurationWatch?.cancel()
        // A cancelled note does not wait for its translation or remaining attachment lookups.
        session.translated?.cancel()
        session.clipTask?.cancel()
        session.furiganaTask?.cancel()
        session.screenshotTask?.let { task ->
            withContext(NonCancellable) { task.cancelAndJoin() }
        }
        val audioFile = (session.sentenceAudio as? SentenceAudioAttachment.Attached)?.file
        if (session.deferredModeEntered) {
            imageHost?.dismissFloatingBar()
            imageHost?.setDeferredCaptureActive(false)
        }
        if (session.currentImage !== session.originalImage) session.currentImage?.close()
        session.originalImage?.close()
        session.picture?.recycle()
        val filesToDelete = buildList {
            audioFile?.let(::add)
            synchronized(session.createdScreenshots) { addAll(session.createdScreenshots) }
            session.screenshot?.let(::add)
        }
        if (filesToDelete.isNotEmpty()) {
            withContext(NonCancellable + Dispatchers.IO) {
                filesToDelete.forEach { it.delete() }
            }
        }
    }

    private suspend fun readClipboardImage(host: NoteImageHost): NoteImage? = when (val clipResult = host.readFromClipboard()) {
        is ClipboardImageResult.Success -> clipResult.image
        ClipboardImageResult.NoImage -> {
            Log.d(TAG, "Clipboard has no image to paste")
            toast(context.getString(R.string.anki_clipboard_no_image))
            null
        }
        ClipboardImageResult.AccessDenied -> {
            Log.w(TAG, "Clipboard image access unavailable")
            toast(context.getString(R.string.anki_clipboard_access_denied))
            null
        }
        ClipboardImageResult.Unreadable -> {
            toast(context.getString(R.string.anki_image_unreadable))
            null
        }
    }

    private suspend fun pickGalleryImage(host: NoteImageHost?): NoteImage? = try {
        host?.pickFromGallery()
    } catch (_: ImagePickerLaunchException) {
        toast(context.getString(R.string.anki_image_picker_launch_failed))
        null
    } catch (_: ImagePickerReadException) {
        toast(context.getString(R.string.anki_image_unreadable))
        null
    }

    private suspend fun acquirePicture(
        session: NotePrepareSession,
        cropEditor: CropEditor,
        scan: Int,
        index: Int,
        noteTerm: Pair<String, String>,
        noteLanguage: Language,
        focus: Box?,
    ): Boolean {
        var showingBar = session.currentImage == null
        var pendingImageSearch = false
        while (true) {
            if (showingBar) {
                val host = imageHost ?: break
                session.enterDeferredMode(host)
                if (pendingImageSearch) {
                    pendingImageSearch = false
                    host.openImageSearch(noteTerm.first, noteLanguage)
                }
                when (host.awaitFloatingBarAction(noteTerm.first, hasOriginal = session.originalImage != null)) {
                    FloatingCaptureBar.Action.Capture -> {
                        val shot = host.captureDeferredScreen()
                        if (shot != null) {
                            session.replaceCurrentImage(shot)
                            showingBar = false
                        }
                    }
                    FloatingCaptureBar.Action.Clipboard -> {
                        readClipboardImage(host)?.let {
                            host.dismissFloatingBar()
                            session.replaceCurrentImage(it)
                            showingBar = false
                        }
                    }
                    FloatingCaptureBar.Action.Gallery -> {
                        val picked = pickGalleryImage(host)
                        if (picked != null) {
                            session.replaceCurrentImage(picked)
                            showingBar = false
                        }
                    }
                    FloatingCaptureBar.Action.BackToOriginal -> {
                        if (session.originalImage != null) {
                            session.replaceCurrentImage(session.originalImage)
                            showingBar = false
                        }
                    }
                    FloatingCaptureBar.Action.WithoutPicture -> {
                        session.picture = null
                        break
                    }
                    FloatingCaptureBar.Action.Cancel -> {
                        return false
                    }
                }
            } else {
                val activeImage = session.currentImage ?: break
                val isOriginal = activeImage === session.originalImage
                val rememberControl = if (isOriginal && activeImage is ScreenNoteImage && cropAreaSettings != null) {
                    val imageBounds = activeImage.bounds
                    val cropSettings = cropAreaSettings.current()
                    // The scan may have closed while reading preferences; do not open an editor afterwards.
                    if (!session.deferredModeEntered && scan != scanNotes.scan) return false
                    CropEditor.RememberControl(
                        initial = cropSettings.rememberArea,
                        remembered = cropSettings.cropFor(imageBounds),
                        updates = cropAreaSettings.settings.map { it.rememberArea }.distinctUntilChanged(),
                        onChange = cropAreaSettings::setRememberArea,
                        onConfirm = { selection -> cropAreaSettings.saveCrop(selection, imageBounds) },
                    )
                } else {
                    null
                }
                val editorFocus = if (isOriginal) focus else null
                var replacementImage: NoteImage? = null
                val cropResult = try {
                    cropEditor.edit(
                        activeImage, editorFocus, rememberControl,
                        allowAlternativeSources = imageHost != null,
                        pasteImage = imageHost?.let { host ->
                            {
                                replacementImage = readClipboardImage(host)
                                replacementImage != null
                            }
                        },
                        pickImage = imageHost?.let { host ->
                            {
                                replacementImage = pickGalleryImage(host)
                                replacementImage != null
                            }
                        },
                    ).also {
                        if (it == CropEditor.CropResult.ImageReplaced) {
                            session.replaceCurrentImage(replacementImage)
                            replacementImage = null
                        }
                    }
                } finally {
                    replacementImage?.close()
                }
                when (cropResult) {
                    is CropEditor.CropResult.Confirmed -> {
                        session.picture = cropResult.bitmap
                        break
                    }
                    CropEditor.CropResult.Cancelled -> {
                        return false
                    }
                    is CropEditor.CropResult.SwitchToDeferred -> {
                        pendingImageSearch = cropResult.openImageSearch
                        showingBar = true
                    }
                    CropEditor.CropResult.ImageReplaced -> Unit
                    CropEditor.CropResult.ImageUnavailable -> {
                        toast(context.getString(R.string.anki_image_unreadable))
                        if (imageHost == null) {
                            return false
                        }
                        if (isOriginal) {
                            session.originalImage?.close()
                            session.originalImage = null
                            session.currentImage = null
                        } else {
                            session.replaceCurrentImage(session.originalImage)
                        }
                        showingBar = session.currentImage == null
                    }
                }
            }
        }
        return true
    }

    private suspend fun PendingNoteController.Operation.runPrepareNote(
        session: NotePrepareSession,
        request: String,
        index: Int,
        noteData: String,
        source: NoteSource,
        scan: Int,
        noteLanguage: Language,
        targetAtPress: NoteTarget?,
        defaultAudio: Boolean,
    ): String? {
        val data = json.decodeFromString<NoteDataDto>(noteData)
        if (data.noteLanguage != null && data.noteLanguage != noteLanguage.code) return null
        val noteTerm = data.term.expression to data.term.reading
        session.term = noteTerm
        val target = targetAtPress ?: notes.freezeTarget(noteLanguage)
        if (!notes.isCurrent(target)) {
            refreshVisibleNoteState()
            toast(context.getString(R.string.anki_operation_settings_changed))
            return null
        }
        val pronunciationConfigChanged = data.pronunciationColors != null &&
            data.pronunciationColors != target.pronunciationColorsInAnki
        val operation = this
        session.configurationWatch = launch {
            notes.targetChanged(target).first { it }
            toast(context.getString(R.string.anki_operation_settings_changed))
            operation.cancel()
        }
        val used = target.markers
        val needsDocumentTitle = "document-title" in used
        val frozen = source.context(false, includeDocumentTitle = needsDocumentTitle)
        requireContext()
        if (scan != scanNotes.scan) return null
        val attachments = attachments()
        val effectiveWithAudio = attachments.audio ?: defaultAudio
        val force = attachments.force
        val noteContext = if (attachments.screenshot && "screenshot" in used) {
            source.context(true, includeDocumentTitle = needsDocumentTitle)
        } else {
            frozen
        }
        session.originalImage = noteContext.image
        session.currentImage = session.originalImage
        if (attachments.audio == true && FieldTemplate.SENTENCE_AUDIO in used &&
            (noteContext.audioContextId == null || audioEditor == null)
        ) {
            toast(context.getString(R.string.anki_sentence_audio_open_failed))
            return null
        }
        val needsSentenceAudio = effectiveWithAudio && FieldTemplate.SENTENCE_AUDIO in used && noteContext.audioContextId != null
        if (!needsSentenceAudio) {
            session.audioLease?.close()
        }
        // Asked now, so it comes while the crop editor is open; the wait counts from when the note is ready.
        val sentence = noteContext.sentence?.text
        if (FieldTemplate.SENTENCE_TRANSLATION in used && sentence != null) {
            session.translated = async { translation.translateForAnki(sentence, noteLanguage, translationSession) }
        }
        // The editor opens first, while the scan it shows is still on the screen.
        if (attachments.screenshot && "screenshot" in used && cropEditor != null && (session.originalImage != null || imageHost != null)) {
            if (!acquirePicture(session, cropEditor, scan, index, noteTerm, noteLanguage, noteContext.focus)) {
                return null
            }
        }
        if (session.deferredModeEntered) {
            imageHost?.dismissFloatingBar()
        }
        if (!needsSentenceAudio) {
            attachmentsReady()
            if (session.deferredModeEntered) {
                imageHost?.setDeferredCaptureActive(false)
                session.deferredModeEntered = false
            }
        }
        // The crop is a bitmap of its own.
        if (session.currentImage !== session.originalImage) session.currentImage?.close()
        session.currentImage = null
        session.originalImage?.close()
        session.originalImage = null
        val values = data.values.toMutableMap()
        val alternatePronunciation = data.alternatePronunciation.mapValuesTo(mutableMapOf()) { (marker, alternate) ->
            if (pronunciationConfigChanged) values.put(marker, alternate).orEmpty() else alternate
        }
        putSentenceValues(noteContext.sentence, values)
        if (needsDocumentTitle) {
            values["document-title"] = escapeHtml(noteContext.documentTitle)
        }
        // ClipboardManager must be obtained on the main thread (Android 7-8 creates a Handler inside it).
        val clipboardData = if ("clipboard-text" in used) currentClip() else null
        if ("clipboard-text" in used) {
            readClipboardText(clipboardData)?.let { values["clipboard-text"] = escapeHtml(it).replace("\n", "<br>") }
        }
        for ((marker, tag) in noteLanguage.support.scriptMarkers) {
            if (marker !in used) continue
            values[marker] = escapeHtml(lookup.inScript(data.term.expression, data.term.reading, tag, noteLanguage))
        }
        session.screenshotTask = session.picture?.let { bmp ->
            BackgroundAttachment(this, Dispatchers.Default) { saveScreenshot(bmp, session.createdScreenshots::add) }
        }
        session.clipTask = if ("audio" in used) {
            BackgroundAttachment(this) {
                chosenClips[noteTerm]?.takeIf { audio.canReuse(it, noteLanguage) }
                    ?: audio.find(noteTerm.first, noteTerm.second, noteLanguage)
            }
        } else {
            null
        }
        val furiganaSentence = noteContext.sentence?.text?.takeIf {
            "sentence-furigana" in used || "sentence-furigana-plain" in used
        }
        session.furiganaTask = furiganaSentence?.let { s ->
            BackgroundAttachment(this) { sentenceFurigana(s, noteLanguage, target.pronunciationColorsInAnki) }
        }
        val prepMutex = Mutex()
        var ankiMediaImported = false
        var cachedPreparation: NotePreparation? = null
        suspend fun ensurePreparation(): NotePreparation {
            cachedPreparation?.let { return it }
            return prepMutex.withLock {
                cachedPreparation?.let { return@withLock it }
                session.furiganaTask?.await()?.putInto(values, alternatePronunciation)
                if (!ankiMediaImported) {
                    if (data.media.isNotEmpty()) {
                        resolveGlossaryMedia(data.media, values, used, noteLanguage)
                    }
                    ankiMediaImported = true
                }
                session.translated?.let { withTimeoutOrNull(translation.ankiWaitTimeoutMs()) { it.await() } }
                    ?.let { values[FieldTemplate.SENTENCE_TRANSLATION] = escapeHtml(it) }
                session.screenshot = session.screenshotTask?.await()
                session.clip = session.clipTask?.await()
                val noteRequest = NoteRequest(
                    values = values,
                    screenshot = session.screenshot,
                    audio = session.clip,
                    alternatePronunciation = alternatePronunciation,
                    matchedText = data.matchedText,
                    hasDeinflectionTrace = data.hasDeinflectionTrace,
                )
                notes.preparation(target, noteRequest, force).also {
                    cachedPreparation = it
                }
            }
        }
        var prepared: NotePreparationResult? = null
        if (effectiveWithAudio && FieldTemplate.SENTENCE_AUDIO in used && noteContext.audioContextId != null && audioEditor != null) {
            val firstMarkers = if (!force) notes.overwriteDuplicateCheckMarkers(target) else null
            val isDuplicateKeep = if (firstMarkers != null) {
                val needsFurigana = "sentence-furigana" in firstMarkers || "sentence-furigana-plain" in firstMarkers
                val needsTranslation = FieldTemplate.SENTENCE_TRANSLATION in firstMarkers
                val checkAlternate = alternatePronunciation.toMutableMap()
                val checkValues = if (needsFurigana || needsTranslation) {
                    values.toMutableMap().also { copy ->
                        if (needsFurigana) {
                            runCatchingNonCancel { session.furiganaTask?.await() }.getOrNull()?.putInto(copy, checkAlternate)
                        }
                        if (needsTranslation) {
                            session.translated?.let { withTimeoutOrNull(translation.ankiWaitTimeoutMs()) { it.await() } }
                                ?.let { copy[FieldTemplate.SENTENCE_TRANSLATION] = escapeHtml(it) }
                        }
                    }
                } else {
                    values
                }
                notes.shouldSkipSentenceAudioForDuplicate(target, checkValues, checkAlternate)
            } else {
                false
            }
            when (val audioResult = audioEditor.edit(noteContext.audioContextId, noteTerm.first, noteTerm.second,
                duplicateKeep = isDuplicateKeep, prepareAudio = { file ->
                    // Track staging before any copy/return suspension can cancel delivery of the editor result.
                    session.sentenceAudio = SentenceAudioAttachment.Attached(file)
                    val preparation = try {
                        ensurePreparation()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Preparing note attachments failed", e.redacted())
                        return@edit false
                    }
                    val result = preparation.prepare(SentenceAudioAttachment.Attached(file))
                    if (result is NotePreparationResult.MediaFailed) false else {
                        prepared = result
                        true
                    }
                })) {
                is AudioEditorResult.Cancelled -> {
                    return null
                }
                is AudioEditorResult.WithoutAudio -> {
                    prepared = null
                    session.sentenceAudio = SentenceAudioAttachment.Omitted
                    session.audioLease?.close()
                    attachmentsReady()
                }
                is AudioEditorResult.WithAudio -> {
                    session.confirmedAudio = audioResult
                    session.sentenceAudio = SentenceAudioAttachment.Attached(audioResult.file)
                    session.audioLease?.close()
                    attachmentsReady()
                }
            }
        }
        // Once a mutation is attempted, keep its actual result rather than cancelling its acknowledgement.
        session.audioLease?.close()
        attachmentsReady()
        if (session.deferredModeEntered) {
            imageHost?.dismissFloatingBar()
            imageHost?.setDeferredCaptureActive(false)
            session.deferredModeEntered = false
        }
        val ready = prepared ?: ensurePreparation().prepare(session.sentenceAudio)
        val screenshotTransferFailed = (ready as? NotePreparationResult.Ready)?.note?.screenshotTransferFailed == true
        val pronunciationTransferFailed = (ready as? NotePreparationResult.Ready)?.note?.pronunciationTransferFailed == true
        val result = when (ready) {
            is NotePreparationResult.Ready -> {
                val writeKey = buildJsonObject {
                    put("language", noteLanguage.code)
                    put("expression", noteTerm.first)
                    put("reading", noteTerm.second)
                    put("sentence", data.lookupSentence ?: noteContext.sentence?.text.orEmpty())
                }
                val written = try {
                    notes.write(ready.note, deadline = NoteWriteDeadline(NOTE_WRITE_FEEDBACK_MS, ::onLateWriteResult)) {
                        session.configurationWatch?.cancel()
                        beginWrite()
                        page.setNoteWrite(writeKey)
                        page.cancelNotePreparation(request)
                    }
                } finally {
                    page.setNoteWrite(null)
                }
                if (written is AddResult.Updated && ready.note.keepsSentenceAudioFields) {
                    toast(context.getString(R.string.anki_sentence_fields_preserved))
                }
                written
            }
            is NotePreparationResult.Stopped -> ready.result
            is NotePreparationResult.MediaFailed -> AddResult.Failed("Failed to transfer note media to Anki")
        }
        // The kind of result only: messages and fields may carry the note's text.
        Log.i(
            TAG,
            "Note: ${result.javaClass.simpleName}, picture ${session.screenshot != null && !screenshotTransferFailed}, " +
                "audio ${session.clip != null && !pronunciationTransferFailed}, " +
                "sentenceAudio ${session.sentenceAudio is SentenceAudioAttachment.Attached}, translation ${FieldTemplate.SENTENCE_TRANSLATION in values}, forced $force",
        )
        if (result is AddResult.Added || result is AddResult.Updated || result is AddResult.AddedNaminori) {
            if (screenshotTransferFailed) {
                toast(context.getString(R.string.anki_image_transfer_failed))
            }
            if (pronunciationTransferFailed) {
                toast(context.getString(R.string.anki_pronunciation_transfer_failed))
            }
            succeeded()
            session.confirmedAudio?.let { audioEditor?.confirm(it) }
        }
        val sentenceScope = duplicateSentenceScope(notes.duplicateCheckMarkers(noteLanguage), noteContext.sentence)
        session.sentenceScope = sentenceScope
        session.profileId = target.profileId
        val (resultState, ids) = report(scan, noteTerm, result, sentenceScope, target.profileId)
        session.opens = ids
        if (result is AddResult.AddedNaminori && resultState == "duplicate_naminori_exists" &&
            notes.cachedActiveProfile(noteLanguage)?.id == target.profileId
        ) {
            naminoriOpenable += index
        }
        return resultState
    }

    /**
     * Shows a note's [state] on the entry of its [term]: the popup may show another word by now, or the same one at
     * another index. [opens] are the notes that entry's 📖 opens. Nothing is shown once the note's [scan] has closed,
     * when the active flashcard profile changed, or when a sentence-scoped note's sentence has been edited meanwhile.
     *
     * @return whether the popup still shows the entry.
     */
    private suspend fun showState(
        scan: Int,
        index: Int,
        term: Pair<String, String>?,
        state: String,
        opens: List<Long>?,
        sentenceScope: String? = null,
        profileId: String? = null,
    ): Boolean {
        if (scan != scanNotes.scan) return false
        if (profileId != null && notes.cachedActiveProfile(language())?.id != profileId) return false
        if (!shouldApplyScopedNoteState(sentenceScope, noteSource().sentence())) {
            return false
        }
        val entry = if (term == null) index else entryOf(currentTerms() ?: return false, index, term) ?: return false
        opens?.let { openableNotes[entry] = it }
        page.setNoteStates(mapOf(entry to state))
        return true
    }

    override fun onOpenNote(index: Int) {
        if (notes.cachedActiveProfile(language())?.kind == FlashcardProfileKind.NAMINORI || index in naminoriOpenable) {
            openNaminoriTarget()
            return
        }
        val ids = openableNotes[index] ?: return
        if (anki.browseNotes(ids)) onAnkiOpened() else toast(context.getString(R.string.anki_not_installed))
    }

    private fun openNaminoriTarget() {
        val launch = runCatching {
            context.packageManager.getLaunchIntentForPackage(NaminoriClient.NAMINORI_PACKAGE)
        }.getOrNull()
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }.onSuccess { onAnkiOpened() }
            return
        }
        scope.launch {
            val offline = withContext(Dispatchers.IO) { isOffline() }
            if (!offline) {
                val intent = Intent(Intent.ACTION_VIEW, NaminoriClient.NAMINORI_DECKS_WEB_URL.toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }.onSuccess { onAnkiOpened() }
            } else {
                toast(context.getString(R.string.overlay_naminori_open_offline))
            }
        }
    }

    override fun onPlayAudio(index: Int, expression: String, reading: String) = play(expression, reading)

    override fun onOpenApp() = onOpenAnkiSettings()

    override fun onNoteWaiting() = toast(context.getString(
        if (notes.isWriting) R.string.audio_scan_write_in_progress else R.string.overlay_note_wait,
    ))

    private fun onLateWriteResult(result: AddResult) {
        scope.launch {
            if (result is AddResult.Added || result is AddResult.Updated) {
                toast(context.getString(R.string.anki_note_write_confirmed))
                if (!pendingNote.isActive && isShowing() && page.noteActions === this@PopupNotes) {
                    duplicateJob?.cancel()
                    duplicateJob = scope.launch { markNotes() }
                }
            }
        }
    }

    override fun onAudioMenu(view: Int, request: Int, expression: String, reading: String) {
        val language = language()
        val settings = audioSettings.cachedSettings(language)
        audioMenu.open(
            view,
            request,
            expression,
            reading,
            language,
            Triple(settings?.wordSources(), settings?.offlineSubSources, audio.collectionVersions(language)),
        )
    }

    private suspend fun loadAudioMenu(expression: String, reading: String, language: Language): PopupAudioMenu.Clips {
        val sources = audioSettings.current(language).wordSources()
        val (candidates, failure) = audio.findCandidates(expression, reading, language)
        val offlinePackCount = audio.offlineCollectionCount(language)
        val items = buildJsonArray {
            for (candidate in candidates) {
                add(buildJsonObject {
                    val source = sourceLabel(candidate, sources.size, offlinePackCount)
                    put("id", candidate.id)
                    put("label", candidate.name.ifEmpty { source })
                    put("detail", if (candidate.name.isEmpty()) hostOf(candidate.url) else source)
                })
            }
            if (candidates.isEmpty() && failure != null) {
                add(buildJsonObject {
                    put("label", audioNotFoundText(context, failure))
                    put("empty", true)
                })
            }
        }
        return PopupAudioMenu.Clips(candidates, items, cacheable = failure == null)
    }

    override fun onPlayClip(request: Int, clipId: String) {
        val (term, candidate) = audioMenu.choose(request, clipId) ?: return
        audioPlayback.request(term, rememberClip = { chosenClips[term] = it }) {
            if (candidate.isSpeech) {
                PronunciationLookup(Pronunciation.Speech.of(term.first, term.second, candidate.language))
            } else {
                val download = audio.downloadClip(candidate, term.first, term.second)
                PronunciationLookup(download.clip?.let(Pronunciation::Clip), download.failure)
            }
        }
    }

    /** Plays the clip chosen for this term in the menu, or the first one the sources have. */
    private fun play(expression: String, reading: String) = audioPlayback.request(expression to reading) {
        val language = language()
        chosenClips[expression to reading]?.takeIf { audio.canReuse(it, language) }?.let {
            PronunciationLookup(Pronunciation.Clip(it))
        } ?: audio.resolvePronunciation(expression, reading, language)
    }

    private fun setAudioFailure(failure: PopupAudioPlayback.Failure?) {
        audioToast?.cancel()
        val message = when (failure) {
            is PopupAudioPlayback.Failure.NoAudio -> audioNotFoundText(context, failure.failure)
            PopupAudioPlayback.Failure.NoVoice -> context.getString(R.string.audio_no_voice)
            null -> null
        }
        audioToast = message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).also(Toast::show) }
    }

    fun release() {
        pendingNote.cancel()
        scanNotes.close()
        audioEditor?.release()
        imageHost?.dismissFloatingBar()
        cropEditor?.cancel()
        actionsRevision++
        actionsJob?.cancel()
        actionsJob = null
        onResultsHidden()
        page.noteActions = null
    }

    fun releaseAudioContext(id: AudioContextId, cancelActive: Boolean = true) {
        audioEditor?.releaseContext(id, cancelActive)
        lastNoteConfig?.let { previous ->
            val config = JsonObject(previous + ("sentenceAudioEligible" to JsonPrimitive(false)))
            lastNoteConfig = config
            page.setNoteConfig(config)
        }
    }

    /**
     * `{sentence-furigana}` and `{sentence-furigana-plain}`: the sentence split into the longest terms the
     * dictionaries know, as Yomitan's scanning parser does, formatted by the page.
     */
    private suspend fun sentenceFurigana(sentence: String, noteLanguage: Language, colored: Boolean): SentenceFurigana? {
        val parts = parseSentence(sentence, noteLanguage) { text, language ->
            lookup.lookup(text, language, extraEntries = false).firstOrNull()
        }
        val input = "${json.encodeToString(parts)}, ${json.encodeToString(noteLanguage.support.languageTag)}"
        val primary = "NoteData.sentenceFurigana($input, $colored)"
        val alternate = if (noteLanguage == Language.CHINESE || noteLanguage == Language.CANTONESE) {
            "NoteData.sentenceFurigana($input, ${!colored}).html"
        } else {
            "null"
        }
        return evaluateJson<SentenceFurigana>("Object.assign($primary, { alternate: $alternate })")
    }

    private fun currentClip(): ClipData? = runCatching {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip
    }.getOrNull()

    private suspend fun readClipboardText(clip: ClipData?): String? = withContext(Dispatchers.IO) {
        runCatching {
            if (clip == null || clip.itemCount == 0) return@withContext null
            val item = clip.getItemAt(0)
            // Skip image-only content URIs so their raw URI string is not pasted as clipboard-text.
            val uri = item.uri
            if (item.text.isNullOrEmpty() && uri != null && context.contentResolver.getType(uri)?.startsWith("image/") == true) {
                return@withContext null
            }
            item.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /** Copies glossary images into AnkiDroid and replaces their placeholders with the stored file names. */
    private suspend fun resolveGlossaryMedia(
        media: List<MediaRef>,
        values: MutableMap<String, String>,
        used: Set<String>,
        noteLanguage: Language,
    ) {
        val needed = values.filterKeys { it in used }.values.joinToString("")
        val stored = mutableMapOf<Pair<String, String>, String>()
        for (ref in media) {
            if (ref.placeholder !in needed) continue
            val name = stored.getOrPut(ref.dictionary to ref.path) {
                val bytes = lookup.media(ref.dictionary, ref.path, noteLanguage) ?: return@getOrPut ""
                val file = withContext(Dispatchers.IO) {
                    File(anki.mediaDirectory(), "${ref.path.hashCode().toUInt()}.${mediaExtension(ref.path)}")
                }
                val markup = try {
                    withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                    anki.addMedia(file, "screenlate_${file.nameWithoutExtension}", AnkiDroid.MediaKind.IMAGE)
                } finally {
                    withContext(Dispatchers.IO + NonCancellable) { file.delete() }
                }
                markup?.let { IMG_SRC.find(it)?.groupValues?.get(1) }.orEmpty()
            }
            values.replaceAll { _, value -> value.replace(ref.placeholder, name) }
        }
    }

    /** Encodes the note's picture, scaled down if a side is too long for WebP (a long imported screenshot). */
    private suspend fun saveScreenshot(bitmap: Bitmap, onCreated: ((File) -> Unit)? = null): File = withContext(Dispatchers.IO) {
        val (width, height) = webpSize(bitmap.width, bitmap.height)
        val fitted = if (width == bitmap.width && height == bitmap.height) bitmap else bitmap.scale(width, height)
        try {
            val mediaDir = anki.mediaDirectory().apply { mkdirs() }
            File.createTempFile("screenshot_", ".webp", mediaDir).also { file ->
                onCreated?.invoke(file)
                try {
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    val written = file.outputStream().use { fitted.compress(format, SCREENSHOT_QUALITY, it) }
                    if (!written) {
                        throw IOException(context.getString(R.string.anki_picture_failed))
                    }
                } catch (t: Throwable) {
                    file.delete()
                    throw t
                }
            }
        } finally {
            if (fitted !== bitmap) fitted.recycle()
        }
    }

    /** The entry state after an add, and the notes its 📖 opens. */
    private fun report(
        scan: Int,
        term: Pair<String, String>,
        result: AddResult,
        sentenceScope: String?,
        profileId: String,
    ): Pair<String?, List<Long>?> =
        when (result) {
            is AddResult.Added -> remember(scan, term, listOf(result.noteId), sentenceScope, profileId)
            is AddResult.Updated -> remember(scan, term, listOf(result.noteId), sentenceScope, profileId)
            is AddResult.Duplicate -> "open" to result.noteIds
            AddResult.DuplicateCheckFailed -> {
                toast(context.getString(R.string.overlay_duplicate_check_failed))
                "duplicate_error" to null
            }
            AddResult.ConfigurationChanged -> {
                toast(context.getString(R.string.anki_operation_settings_changed))
                "" to null
            }
            AddResult.NotConfigured -> {
                toast(context.getString(R.string.anki_not_configured))
                "error" to null
            }
            AddResult.WriteInProgress -> {
                toast(context.getString(R.string.audio_scan_write_in_progress))
                "" to null
            }
            AddResult.Unconfirmed -> {
                Log.w(TAG, "AnkiDroid did not confirm the note write before the deadline")
                toast(context.getString(R.string.anki_note_write_delayed))
                null to null
            }
            is AddResult.Unavailable -> {
                toast(
                    context.getString(
                        if (result.availability == AnkiAvailability.NOT_INSTALLED) R.string.anki_not_installed else R.string.anki_no_permission,
                    ),
                )
                "error" to null
            }
            AddResult.Rejected -> {
                Log.w(TAG, "AnkiDroid rejected the note")
                toast(context.getString(R.string.anki_error, context.getString(R.string.anki_rejected)))
                "error" to null
            }
            is AddResult.Failed -> {
                toast(context.getString(R.string.anki_error, result.message))
                "error" to null
            }
            is AddResult.AddedNaminori -> {
                val message = naminoriAddedMessage(context, result)
                toast(message)
                scanNotes.add(scan, term, emptyList(), sentenceScope, profileId)
                "duplicate_naminori_exists" to null
            }
            is AddResult.NaminoriFailed -> {
                toast(context.getString(naminoriErrorStringRes(result.error)))
                if (result.error == NaminoriError.Unauthorized ||
                    result.error == NaminoriError.Offline ||
                    result.error == NaminoriError.DeckNotFound
                ) {
                    statusCache.clear()
                }
                "error" to null
            }
        }

    private fun remember(
        scan: Int,
        term: Pair<String, String>,
        ids: List<Long>,
        sentenceScope: String?,
        profileId: String,
    ): Pair<String, List<Long>> {
        scanNotes.add(scan, term, ids, sentenceScope, profileId)
        return "added" to ids
    }

    private fun sourceLabel(candidate: AudioCandidate, sourceCount: Int, offlinePackCount: Int): String {
        val name = candidate.offline?.let { offline ->
            OfflineAudioOrdering.offlinePopupSourceLabel(
                collectionName = offline.collectionName,
                offlinePackCount = offlinePackCount,
                defaultLabel = context.getString(R.string.overlay_audio_offline),
            )
        } ?: context.getString(candidate.source.type.label)
        return if (sourceCount > 1) "${candidate.sourceIndex + 1}. $name" else name
    }

    private fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    @Serializable
    private data class NoteDataDto(
        val noteLanguage: String? = null,
        val lookupSentence: String? = null,
        val matchedText: String? = null,
        val hasDeinflectionTrace: Boolean = false,
        val values: Map<String, String>,
        val media: List<MediaRef> = emptyList(),
        val term: TermDto,
        val alternatePronunciation: Map<String, String> = emptyMap(),
        val pronunciationColors: Boolean? = null,
    )

    @Serializable
    private data class DuplicateDataDto(val values: Map<String, String>, val alternatePronunciation: Map<String, String>)

    @Serializable
    private data class SentenceFurigana(val html: String, val plain: String, val alternate: String? = null) {
        fun putInto(values: MutableMap<String, String>, alternatePronunciation: MutableMap<String, String>) {
            values["sentence-furigana"] = html
            values["sentence-furigana-plain"] = plain
            if (alternate != null && alternate != html) alternatePronunciation["sentence-furigana"] = alternate
        }
    }

    @Serializable
    private data class TermDto(val expression: String, val reading: String = "")

    @Serializable
    private data class MediaRef(val dictionary: String, val path: String, val placeholder: String)

    private companion object {
        const val NOTE_WRITE_FEEDBACK_MS = 10_000L
        const val TAG = "PopupNotes"
        const val DUPLICATE_CHECK_DELAY_MS = 100L
        const val NAMINORI_STATUS_DELAY_MS = 400L
        const val ANKI_STATUS_TTL_MS = 5_000L
        const val AUTO_PLAY_DELAY_MS = 500L
        const val SCREENSHOT_QUALITY = 85
        val IMG_SRC = Regex("""src="([^"]+)"""")
    }
}

internal data class ActiveProfileNoteFlags(
    val configured: Boolean,
    val duplicateCheck: Boolean,
    val duplicateBehavior: DuplicateBehavior,
    val screenshotByDefault: Boolean,
    val pronunciationColorsInAnki: Boolean,
)

internal fun activeProfileNoteFlags(profile: FlashcardProfile?): ActiveProfileNoteFlags = ActiveProfileNoteFlags(
    configured = profile?.configured == true,
    duplicateCheck = profile?.duplicateCheck ?: false,
    duplicateBehavior = profile?.duplicateBehavior ?: DuplicateBehavior.PREVENT,
    screenshotByDefault = profile?.screenshotByDefault ?: false,
    pronunciationColorsInAnki = profile?.pronunciationColorsInAnki ?: false,
)

internal fun naminoriDuplicateUiState(kind: DuplicateMatchKind): String = when (kind) {
    DuplicateMatchKind.CHECK_FAILED -> "duplicate_error"
    DuplicateMatchKind.NAMINORI_EXISTS -> "duplicate_naminori_exists"
    DuplicateMatchKind.OTHER_DECK_ONLY -> "duplicate_other_deck"
    DuplicateMatchKind.IN_TARGET_DECK, DuplicateMatchKind.NONE -> ""
}

internal fun naminoriAddedMessage(context: Context, result: AddResult.AddedNaminori): String = when {
    result.silentAudioDropped -> context.getString(R.string.overlay_naminori_added_silent_audio_dropped)
    result.tagsFailed -> context.getString(R.string.overlay_naminori_tags_failed)
    result.addedAsExample -> {
        val deck = result.deckName?.takeIf { it.isNotBlank() }
        if (deck != null) context.getString(R.string.overlay_naminori_added_example_deck, deck)
        else context.getString(R.string.overlay_naminori_added_example)
    }
    else -> {
        val deck = result.deckName?.takeIf { it.isNotBlank() }
        if (deck != null) context.getString(R.string.overlay_naminori_added_deck, deck)
        else context.getString(R.string.overlay_naminori_added)
    }
}

@androidx.annotation.StringRes
internal fun naminoriErrorStringRes(error: NaminoriError): Int = when (error) {
    NaminoriError.Offline -> CoreAnkiR.string.anki_problem_naminori_offline
    NaminoriError.NoToken -> CoreAnkiR.string.anki_problem_naminori_no_token
    NaminoriError.Unauthorized -> CoreAnkiR.string.anki_problem_naminori_token_invalid
    is NaminoriError.RateLimited -> R.string.overlay_naminori_error_rate_limited
    NaminoriError.QuotaExceeded -> R.string.overlay_naminori_error_quota
    NaminoriError.PayloadTooLarge -> R.string.overlay_naminori_error_too_large
    NaminoriError.SilentAudio -> R.string.overlay_naminori_error_server
    NaminoriError.DeckNotFound -> CoreAnkiR.string.anki_problem_naminori_deck_missing
    NaminoriError.Timeout -> R.string.overlay_naminori_error_timeout
    NaminoriError.NetworkError -> R.string.overlay_naminori_error_network
    is NaminoriError.ServerError, NaminoriError.BadResponse -> R.string.overlay_naminori_error_server
}

internal val SENTENCE_DUPLICATE_MARKERS = setOf(
    "sentence",
    "cloze-prefix",
    "cloze-body",
    "cloze-suffix",
    "sentence-furigana",
    "sentence-furigana-plain",
    FieldTemplate.SENTENCE_TRANSLATION,
)

internal fun escapeHtml(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal fun putSentenceValues(sentence: Sentence?, values: MutableMap<String, String>) {
    sentence ?: return
    values["sentence"] = escapeHtml(sentence.text)
    values["cloze-prefix"] = escapeHtml(sentence.prefix)
    values["cloze-body"] = escapeHtml(sentence.body)
    values["cloze-suffix"] = escapeHtml(sentence.suffix)
}

internal fun duplicateSentenceScope(markers: Set<String>, sentence: Sentence?): String? =
    if (markers.any { it in SENTENCE_DUPLICATE_MARKERS }) sentence?.text.orEmpty() else null

internal fun shouldApplyScopedNoteState(noteSentenceScope: String?, currentSentence: Sentence?): Boolean =
    noteSentenceScope == null || currentSentence?.text.orEmpty() == noteSentenceScope

internal data class CachedTranslationCheck(
    val cachedTranslation: String?,
    val skipDuplicateCheck: Boolean,
)

internal fun cachedTranslationForDuplicateCheck(
    markers: Set<String>,
    sentence: Sentence?,
    lookupCached: (String) -> String?,
): CachedTranslationCheck {
    if (FieldTemplate.SENTENCE_TRANSLATION !in markers) {
        return CachedTranslationCheck(cachedTranslation = null, skipDuplicateCheck = false)
    }
    val cached = sentence?.text?.let(lookupCached)
    return CachedTranslationCheck(cachedTranslation = cached, skipDuplicateCheck = cached == null)
}

internal sealed interface AudioReasonText {
    data class Literal(val text: String) : AudioReasonText
    data class Resource(@androidx.annotation.StringRes val resId: Int) : AudioReasonText
}

internal fun audioFailureReasonText(failure: AudioLookupFailure, localNetworkDenied: Boolean): AudioReasonText {
    if (localNetworkDenied) return AudioReasonText.Resource(R.string.audio_reason_local_network)
    val error = failure.error
    return when (error.kind) {
        AudioError.Kind.HTTP_STATUS ->
            if (error.type.startsWith("HTTP ")) AudioReasonText.Literal(error.type)
            else AudioReasonText.Resource(R.string.audio_reason_server_error)
        AudioError.Kind.NOT_FOUND -> AudioReasonText.Resource(R.string.audio_reason_not_found)
        AudioError.Kind.OFFLINE_MODE -> AudioReasonText.Resource(R.string.audio_reason_offline)
        AudioError.Kind.REFUSED -> AudioReasonText.Resource(R.string.audio_reason_refused)
        AudioError.Kind.TIMEOUT -> AudioReasonText.Resource(R.string.audio_reason_timeout)
        AudioError.Kind.SECURE_CONNECTION -> AudioReasonText.Resource(R.string.audio_reason_ssl)
        AudioError.Kind.NOT_A_LIST,
        AudioError.Kind.SOURCE_LIST,
        -> AudioReasonText.Resource(R.string.audio_reason_bad_format)
        AudioError.Kind.OTHER -> AudioReasonText.Resource(R.string.audio_reason_error)
    }
}

internal fun audioNotFoundText(context: Context, failure: AudioLookupFailure?): String {
    if (failure == null) return context.getString(R.string.audio_not_found)
    val reason = when (val display = audioFailureReasonText(failure, LocalNetwork.isPermissionMissing(context, failure.sourceUrl))) {
        is AudioReasonText.Literal -> display.text
        is AudioReasonText.Resource -> context.getString(display.resId)
    }
    return context.getString(R.string.audio_not_found_reason, reason)
}
