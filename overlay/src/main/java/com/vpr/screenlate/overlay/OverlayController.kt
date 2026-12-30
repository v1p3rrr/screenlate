package com.vpr.screenlate.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowMetrics
import android.widget.Toast
import androidx.core.net.toUri
import com.vpr.screenlate.core.ai.AiActionDispatcher
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiDispatchOutcome
import com.vpr.screenlate.core.ai.AiError
import com.vpr.screenlate.core.ai.AiOutcome
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.AnkiStatus
import com.vpr.screenlate.core.anki.SentenceAudioStartStatus
import com.vpr.screenlate.core.anki.message
import com.vpr.screenlate.core.anki.naminori.NaminoriClient
import com.vpr.screenlate.core.anki.settings.FlashcardProfile
import com.vpr.screenlate.core.anki.settings.FlashcardProfileKind
import com.vpr.screenlate.overlay.anki.AudioEditorController
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.SentenceAudioStaging
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.common.language.bubbleGlyph
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.diagnostics.BackgroundDiagnostics
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redactUrl
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.diagnostics.OverlayLifecycleState
import com.vpr.screenlate.core.common.diagnostics.ProcessDiagnostics
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import com.vpr.screenlate.core.common.settings.ThemeMode
import com.vpr.screenlate.core.common.settings.isDark
import com.vpr.screenlate.core.common.theme.AppPaletteConfig
import com.vpr.screenlate.core.common.theme.wallpaperAccents
import com.vpr.screenlate.core.common.theme.withWallpaperColor
import com.vpr.screenlate.core.ocr.CompositeOcr
import com.vpr.screenlate.core.ocr.LensPausedException
import com.vpr.screenlate.core.ocr.NoDeviceOcrException
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrEngines
import com.vpr.screenlate.core.ocr.OcrOptions
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrUpdate
import com.vpr.screenlate.core.ocr.OfflineException
import com.vpr.screenlate.core.ocr.ScreenBands
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition
import com.vpr.screenlate.core.ocr.lens.LensHttpException
import com.vpr.screenlate.core.ocr.withMissingFrom
import com.vpr.screenlate.core.photos.LookupSource
import com.vpr.screenlate.core.photos.LookupSources
import com.vpr.screenlate.core.photos.PhotoDocuments
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.dictionary.api.covers
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.DictionaryTagNotes
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.dictionary.api.settings.LookupSettings
import com.vpr.screenlate.overlay.ai.AiContextHelper
import com.vpr.screenlate.overlay.ai.AiExternalHandoff
import com.vpr.screenlate.overlay.ai.HandoffResult
import com.vpr.screenlate.overlay.anki.NoteContext
import com.vpr.screenlate.overlay.anki.NoteSource
import com.vpr.screenlate.core.common.network.GoogleDomains
import com.vpr.screenlate.overlay.anki.ClipboardImageResult
import com.vpr.screenlate.overlay.anki.ImagePickerCoordinator
import com.vpr.screenlate.overlay.anki.NoteImage
import com.vpr.screenlate.overlay.anki.NoteImageHost
import com.vpr.screenlate.overlay.anki.NoteImageSources
import com.vpr.screenlate.overlay.anki.PhotoNoteImage
import com.vpr.screenlate.overlay.anki.PopupNotes
import com.vpr.screenlate.overlay.anki.ScreenNoteImage
import com.vpr.screenlate.core.media.AudioContextId
import com.vpr.screenlate.core.media.AudioRecordSource
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.media.SentenceRecordingState
import com.vpr.screenlate.core.media.SentenceRecorder
import com.vpr.screenlate.overlay.capture.AccessibilityReadRunner
import com.vpr.screenlate.overlay.capture.AccessibilityText
import com.vpr.screenlate.overlay.capture.CaptureException
import com.vpr.screenlate.overlay.capture.CapturedScreen
import com.vpr.screenlate.overlay.capture.MediaProjectionHolder
import com.vpr.screenlate.overlay.capture.MediaProjectionService
import com.vpr.screenlate.overlay.capture.ScreenCapturer
import com.vpr.screenlate.overlay.capture.SharedScreenshot
import com.vpr.screenlate.overlay.fonts.PageAppearance
import com.vpr.screenlate.overlay.media.AutoPauseWindowCoordinator
import com.vpr.screenlate.overlay.media.VideoAutoPauseController
import com.vpr.screenlate.overlay.popup.PopupController
import com.vpr.screenlate.overlay.sentence.EffectiveSentence
import com.vpr.screenlate.overlay.sentence.SentenceContextBuilder
import com.vpr.screenlate.overlay.sentence.SentenceEditorState
import com.vpr.screenlate.overlay.sentence.SentenceOverride
import com.vpr.screenlate.overlay.sentence.SentenceOverrides
import com.vpr.screenlate.overlay.settings.AimMode
import com.vpr.screenlate.overlay.settings.DockSide
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.settings.SmallTextMode
import com.vpr.screenlate.overlay.settings.TextSource
import com.vpr.screenlate.overlay.source.ScreenReader
import com.vpr.screenlate.overlay.source.ScreenReads
import com.vpr.screenlate.overlay.source.SourceChange
import com.vpr.screenlate.overlay.source.SourceChangedException
import com.vpr.screenlate.overlay.source.TextFrame
import com.vpr.screenlate.overlay.source.glyphLanguage
import com.vpr.screenlate.overlay.source.hitTest
import com.vpr.screenlate.overlay.source.sourceChange
import com.vpr.screenlate.overlay.ui.BubbleFrame
import com.vpr.screenlate.overlay.ui.BubbleMenu
import com.vpr.screenlate.overlay.ui.BubbleView
import com.vpr.screenlate.overlay.ui.BubbleWindowMover
import com.vpr.screenlate.overlay.ui.CropEditor
import com.vpr.screenlate.overlay.ui.CropFocus
import com.vpr.screenlate.overlay.ui.DiagnosticsHud
import com.vpr.screenlate.overlay.ui.FlagCodes
import com.vpr.screenlate.overlay.ui.FloatingCaptureBar
import com.vpr.screenlate.overlay.ui.Flags
import com.vpr.screenlate.overlay.ui.DockPlacement
import com.vpr.screenlate.overlay.ui.LayerView
import com.vpr.screenlate.overlay.ui.OverlayWindows
import com.vpr.screenlate.overlay.ui.SentenceEditorOverlay
import com.vpr.screenlate.overlay.ui.TextSelectionModel
import com.vpr.screenlate.overlay.ui.TextSelectionOverlay
import com.vpr.screenlate.overlay.ui.WindowMetricsCompat
import com.vpr.screenlate.overlay.web.LookupPage
import com.vpr.screenlate.overlay.translate.ExternalTranslatorApps
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.overlay.translate.TranslationChoice
import com.vpr.screenlate.overlay.web.PageState
import com.vpr.screenlate.overlay.web.PageTheme
import com.vpr.screenlate.overlay.web.noResultsText
import com.vpr.screenlate.overlay.install.LanguageInstallation
import com.vpr.screenlate.overlay.install.noDeviceOcrMessageRes
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import com.vpr.screenlate.core.translate.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Owns the overlay windows and the bubble state machine: docked → dragging → floating.
 *
 * OCR runs only when the bubble is pulled out of the dock or tapped; aiming afterwards reuses that result. Each
 * pull-out or tap reads the lookup source of that moment ([LookupSources]): the screen, or a photo shown by the
 * Camera page, whose stored text is aimed at without a screenshot or recognition.
 */
class OverlayController(
    private val service: AccessibilityService,
    private val ocr: CompositeOcr,
    private val overlaySettings: OverlaySettingsRepository,
    private val appSettings: AppSettingsRepository,
    private val lookup: DictionaryLookup,
    private val pageAppearance: PageAppearance,
    private val anki: AnkiServices,
    private val translation: SentenceTranslation,
    private val ai: AiServices? = null,
    private val profiles: LanguageProfiles,
    private val installation: LanguageInstallation,
    private val lookupSources: LookupSources,
    private val photos: PhotoDocuments,
    private val stopDiagnostics: ServiceStopDiagnostics,
    private val sentenceRecorder: SentenceRecorder? = null,
    private val recordingSettings: RecordingSettingsRepository? = null,
    private val videoAutoPause: VideoAutoPauseController = VideoAutoPauseController.create(service),
    private val foregroundPackageProvider: suspend () -> String? = { null },
    private val visiblePackagesProvider: suspend () -> List<String> = { emptyList() },
    private val scope: CoroutineScope,
) {
    /** Anki and audio dependencies, grouped to keep the constructor short. */
    class AnkiServices(
        val ankiDroid: AnkiDroid,
        val notes: AnkiNotes,
        val audio: AudioFinder,
        val audioSettings: AudioSettingsRepository,
        val player: AudioPlayer,
        val cropAreaSettings: CropAreaRepository,
        val sentenceAudioStaging: SentenceAudioStaging,
    )

    /** AI scenario and dispatch dependencies, grouped to keep the constructor short. */
    class AiServices(
        val settings: AiSettingsRepository,
        val availability: AiAvailability,
        val dispatcher: AiActionDispatcher,
    )

    private enum class State { DOCKED, DRAGGING, FLOATING }

    /**
     * What the popup shows for one lookup; kept to re-render on theme or OCR status changes. [start] is where the
     * shown text begins on screen, which is before the aimed character inside a Latin word.
     */
    private data class LookupView(
        val text: String,
        val matched: Int,
        val results: List<LookupResult>,
        val message: String?,
        val start: TextPosition? = null,
        /** The layout [start] belongs to; a newer scan result may have replaced the current one since. */
        val layout: TextLayout? = null,
        /** Monotonic identifier of [layout] so same-coordinate paragraphs across layouts never collide. */
        val layoutId: Long = 0L,
        /** The first character's kanji entry, shown when no word was found. */
        val kanji: KanjiResult? = null,
        /** The looked-up word on screen. */
        val anchor: Box? = null,
        /** The text the lookup ran on; it starts before [text] where the words before the aimed one were looked up too. */
        val query: String = text,
        /** UTF-16 index in [query] of the aimed character. */
        val aimedCharAt: Int = 0,
        /** The aimed word was recognized in a screenshot rather than read from the app (`LookupOptions.fromOcr`). */
        val fromOcr: Boolean = false,
        val noteSourceId: String? = null,
    )

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var bubbleSize = (OverlaySettings.DEFAULT_BUBBLE_DP * density).roundToInt()
    private val touchSlop = ViewConfiguration.get(service).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())
    private val vibrator = service.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }

    private val bubbleView = BubbleView(service).apply { diameter = bubbleSize }
    private val bubbleParams = OverlayWindows.bubbleParams(bubbleSize)
    private val bubbleWindow = BubbleWindowMover(
        initial = BubbleFrame(DockPlacement.Window(0, 0, bubbleSize, bubbleSize), bubbleSize / 2f, bubbleSize / 2f, null),
        update = ::showBubbleFrame,
        // A posted message runs after the traversal that sends the update: until then the traversal holds back the
        // main thread's other messages.
        afterUpdate = { next -> if (attached) mainHandler.post(next) else next() },
    )
    private val layerView = LayerView(service)
    private val layerParams = OverlayWindows.layerParams()
    private val popup = PopupController(service, windowManager, PopupCallbacks(), isOffline = appSettings::blocksRemoteAccess)
    private val bubbleMenu = BubbleMenu(service, windowManager)
    private val textSelection = TextSelectionOverlay(service, windowManager)
    private val sentenceEditor = SentenceEditorOverlay(service)
    private val sentenceOverrides = SentenceOverrides()
    private var sentenceEditorReturning = false
    private var sentenceEditorReturnJob: Job? = null
    private var pendingSentenceReturnReveal: (() -> Unit)? = null
    private var pushedViewDepth = 0
    // The screenshot callback copies the image into a bitmap, which should not hold up the main thread.
    private val capturer = ScreenCapturer.create(service, Dispatchers.Default.asExecutor())
    private val accessibilityText = AccessibilityText(service)
    private val accessibilityReads = AccessibilityReadRunner(scope)
    private val screenReads = ScreenReads({ lookupSources.source.value }, ControllerScreenReader())
    private var currentScanAudioContextId: AudioContextId? = null
    private var recordingStartJob: Job? = null
    private var recordingStopJob: Job? = null

    private fun releaseCurrentScanAudioContext(cancelActive: Boolean = true) {
        val id = currentScanAudioContextId ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { sentenceRecorder?.releaseContext(id) }
        }
        popupNotes.releaseAudioContext(id, cancelActive)
        currentScanAudioContextId = null
    }
    /** The language switched to last; the next scan takes it, by a tap or when the bubble leaves the dock. */
    private var activeLanguage = profiles.cachedState?.active ?: Language.JAPANESE
    private var languages = profiles.cachedState ?: LanguageProfilesState.DEFAULT
    private var bubbleLanguageWrite: Job? = null
    private var bubbleLanguageRevision = 0L

    /** The open scan's language: a switch in the hold menu applies from the next scan, or once the bubble has docked. */
    private val scanLanguage = MutableStateFlow(activeLanguage)
    private val language: Language get() = scanLanguage.value

    private val audioEditorController: AudioEditorController? = sentenceRecorder?.let { recorder ->
        AudioEditorController(
            context = service,
            page = popup.page,
            popupController = popup,
            sentenceRecorder = recorder,
            recordingSettings = recordingSettings,
            sentenceAudioStaging = anki.sentenceAudioStaging,
            onVisibilityChanged = ::onAudioEditorVisibilityChanged,
            onOpenAnkiSettings = {
                OverlayIntents.openAnkiSettings(service, language)
                dock(resumeVideo = false)
            },
        )
    }

    private val floatingCaptureBar = FloatingCaptureBar(service, windowManager)
    private var deferredCaptureActive = false
    private var galleryOverLookup = false
    private var galleryRestoreJob: Job? = null
    private val externalImageUiActive: Boolean get() = deferredCaptureActive || galleryOverLookup

    private val noteImageHost = object : NoteImageHost {
        override fun setDeferredCaptureActive(active: Boolean) {
            if (deferredCaptureActive == active) return
            deferredCaptureActive = active
            if (active) {
                layerView.clearAll()
                bubbleView.showCenterDot = false
                concealLookupForImageSource()
            } else {
                floatingCaptureBar.dismiss()
                if (!popup.isAudioEditorActive) {
                    cancelAiPanelJob()
                    cancelTranslateJob()
                    popup.hide()
                }
                popup.setConcealedForDeferred(false)
                if (shouldShowBubble()) {
                    setBubbleVisible(!popup.isAudioEditorActive)
                } else if (attached) {
                    detachOverlay(stopRecording = !settings.bubbleVisible)
                }
                reconcileLookupSource()
            }
        }

        private fun concealLookupForImageSource() {
            bubbleMenu.dismiss()
            textSelection.dismiss()
            dismissSentenceEditorForced(restoreBubble = false)
            setBubbleVisible(false)
            popup.setConcealedForDeferred(true)
        }

        private fun restoreLookupAfterGallery() {
            if (!attached || shouldShowBubble()) {
                popup.setConcealedForDeferred(false)
                if (attached) setBubbleVisible(!popup.isAudioEditorActive)
            } else {
                detachOverlay(stopRecording = !settings.bubbleVisible)
                popup.setConcealedForDeferred(false)
            }
            reconcileLookupSource()
        }

        override fun openImageSearch(word: String, language: Language) {
            val domain = GoogleDomains.domain(language)
            val langCode = language.code
            val hl = if (domain == "www.google.com" && langCode.isNotEmpty() && langCode != "en") {
                "&hl=${android.net.Uri.encode(langCode)}"
            } else {
                ""
            }
            val url = "https://$domain/search?q=${android.net.Uri.encode(word)}&tbm=isch$hl"
            runCatching {
                service.startActivity(
                    Intent(Intent.ACTION_VIEW, url.toUri())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                Log.w(TAG, "Opening Google Images failed", it.redacted())
                Toast.makeText(service, R.string.anki_image_search_failed, Toast.LENGTH_SHORT).show()
            }
        }

        override suspend fun awaitFloatingBarAction(word: String, hasOriginal: Boolean): FloatingCaptureBar.Action =
            floatingCaptureBar.awaitAction(word, hasOriginal, dark = isDarkTheme(), eInk = eInk)

        override suspend fun captureDeferredScreen(): NoteImage? {
            floatingCaptureBar.concealForCapture()
            val screen = screenBounds()
            val centerX = (screen.left + screen.width / 2f).roundToInt()
            val centerY = (screen.top + screen.height / 2f).roundToInt()
            return try {
                val captured = capturer.capture(centerX, centerY, settings.multiWindowCapture) { displayCapture ->
                    setOverlaysAlpha(0f)
                    try {
                        delay(HIDE_FRAME_MS)
                        displayCapture()
                    } finally {
                        setOverlaysAlpha(1f)
                    }
                }
                floatingCaptureBar.dismiss()
                ScreenNoteImage(SharedScreenshot(captured))
            } catch (_: CaptureException.SecureWindow) {
                Toast.makeText(service, R.string.overlay_error_secure, Toast.LENGTH_SHORT).show()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Deferred screen capture failed", e.redacted())
                Toast.makeText(service, R.string.overlay_error_capture, Toast.LENGTH_SHORT).show()
                null
            }
        }

        override suspend fun pickFromGallery(): NoteImage? {
            if (deferredCaptureActive) return ImagePickerCoordinator.pickImage(service)
            galleryRestoreJob?.cancel()
            return try {
                if (!galleryOverLookup) {
                    galleryOverLookup = true
                    concealLookupForImageSource()
                }
                ImagePickerCoordinator.pickImage(service)
            } finally {
                // Keep the lookup protected until the picker's closing task gives up focus.
                galleryRestoreJob = scope.launch {
                    delay(GALLERY_RETURN_FOCUS_MS)
                    currentForegroundPackage()?.let(::onForegroundApp)
                    galleryOverLookup = false
                    if (!deferredCaptureActive) restoreLookupAfterGallery()
                }
            }
        }

        override suspend fun readFromClipboard(): ClipboardImageResult =
            NoteImageSources.readClipboardImage(service, windowManager)

        override fun dismissFloatingBar() {
            floatingCaptureBar.dismiss()
        }
    }

    private val popupNotes = PopupNotes(
        context = service,
        scope = scope,
        page = popup.page,
        anki = anki.ankiDroid,
        notes = anki.notes,
        audio = anki.audio,
        audioSettings = anki.audioSettings,
        player = anki.player,
        lookup = lookup,
        language = { language },
        isShowing = { popup.isShowing && !popup.isAudioEditorActive && !externalImageUiActive },
        noteSource = ::noteSource,
        translation = translation,
        cropEditor = CropEditor(service, windowManager),
        imageHost = noteImageHost,
        cropAreaSettings = anki.cropAreaSettings,
        audioEditor = audioEditorController,
        recordingSettings = recordingSettings,
        isOffline = appSettings::blocksRemoteAccess,
        currentAudioContext = { currentScanAudioContextId },
        currentNoteSourceId = {
            shownLookup?.noteSourceId?.takeIf { scanSource is LookupSource.Photo || language == activeLanguage }
        },
        onPreparationRetired = {
            mainHandler.post {
                if (scope.isActive) {
                    applyOutsideTapMode()
                    reconcileLookupSource()
                }
            }
        },
        onAnkiOpened = { dock(resumeVideo = false) },
        onNoteAdded = {
            if (settings.hideAfterAdd) {
                Log.d(TAG, "Popup closed after adding a note")
                dismissPopup()
            }
        },
        onOpenAnkiSettings = {
            // The settings the grey ➕ explains: those of the popup's language, the photo's over a photo.
            OverlayIntents.openAnkiSettings(service, language)
            dock(resumeVideo = false)
        },
    )

    private val diagnosticsHud = DiagnosticsHud(
        context = service,
        windowManager = windowManager,
        onClose = { scope.launch { overlaySettings.setDiagnosticsHud(false) } },
    )

    private var settings = OverlaySettings()
    private var settingsApplied = false
    private var appliedOfflineMode = false
    private var appliedForegroundPackage: String? = null
    @Volatile
    private var hasUsableNaminoriToken = false
    private var lastObservedFlashcardProfile: Pair<Language, String?>? = null
    private var lastScreen: Box? = null
    private var cachedPhotoUsableBounds: Box? = null
    private val appLabelCache: MutableMap<String, String> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_APP_LABEL_CACHE
        },
    )
    private var scanLength = LookupSettings.DEFAULT_SCAN_LENGTH
    private var themeMode = ThemeMode.SYSTEM
    private var eInk = false
    private var state = State.DOCKED
    private var attached = false

    /** A finger is on the bubble. */
    private var touching = false

    private var scanJob: Job? = null

    /** Counts scans; a note compares it to tell whether the scan it was started in is still open. */
    private var scanId = 0

    private var offlineMode: Boolean = appSettings.cachedOfflineMode ?: false

    private val effectiveOcrEngines: OcrEngines
        get() = settings.effectiveOcrEngines(offlineMode)

    private var layout: TextLayout? = null
    private var layoutSequence = 0L
    private var currentLayoutId = 0L
    private var ocrFinal = false
    private var ocrEngine: OcrEngineType? = null
    private var ocrOffline = false
    private var lensError: Throwable? = null
    private var hit: TextPosition? = null
    private var aim: Pair<Float, Float>? = null

    /** The source the bubble is out over, taken when it left the dock or was tapped; null while docked. */
    private var scanSource: LookupSource? = null
        set(value) {
            field = value
            frame = (value as? LookupSource.Photo)?.let { TextFrame.Photo(it.viewport) } ?: TextFrame.Screen
            layerView.clip = frame.clip
        }

    /** Where [layout] lies on the screen. */
    private var frame: TextFrame = TextFrame.Screen

    /** The layout of the photo text attached last, by photo and revision, kept for the next pull-out over it. */
    private var photoLayout: Pair<Pair<Long, Int>, TextLayout>? = null

    /** The photo the bubble was out over stopped being the source during a touch: the bubble docks when it ends. */
    private var dockOnRelease = false

    /** The user closed the popup and the bubble has not moved since: more text under the aim does not reopen it. */
    private var popupDismissed = false
    private var pendingSingleTap: Runnable? = null
    private var foregroundPackage: String? = null
    private var lookupJob: Job? = null
    private var popupRefreshJob: Job? = null
    private var shownLookup: LookupView? = null
    private val hasSentenceContextFlow = MutableStateFlow(false)
    private val aiMenuRefreshTick = MutableStateFlow(0)
    private val aiPanelRunner = AiPanelRunner(scope)
    private var lastWebViewUnavailableToastAt: Long? = null
    private var translateJob: Job? = null
    private var translateRequestId = 0

    /** Expression and reading of the word the last vibration was for. */
    private var hapticWord: Pair<String, String>? = null
    private var screenshot: SharedScreenshot? = null
    /** True when the current scan used app text without taking a screenshot, so Anki export captures on demand. */
    private var screenshotSkipped = false
    private var onDeviceLoaded = false
    private var bandTimer: Job? = null
    private val bandJobs = mutableListOf<Job>()
    private val requestedBands = mutableSetOf<Int>()

    private val json = Json

    /** What the page was given last; the lookup keeps the same lists until the dictionaries change. */
    private var pageStyles: List<DictionaryStyle>? = null
    private var pageTagNotes: List<DictionaryTagNotes>? = null
    private var pageStylesJob: Job? = null

    private val autoPauseCoordinator = AutoPauseWindowCoordinator(
        videoAutoPause = videoAutoPause,
        ownPackage = service.packageName,
        scope = scope,
        visiblePackagesProvider = ::currentVisiblePackages,
        isDocked = { state == State.DOCKED },
        isAutoPauseEnabled = { settings.videoAutoPause },
        isAutoResumeEnabled = { settings.videoAutoResume },
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        lastScreen = screenBounds()
        scope.launch {
            val initial = foregroundPackageProvider() ?: return@launch
            if (foregroundPackage == null) {
                foregroundPackage = initial
                applySettings(settings)
            }
        }
        bubbleView.setOnTouchListener(BubbleTouchListener())
        showGlyph()
        val initialPalette = (appSettings.cachedPaletteConfig ?: AppPaletteConfig()).withWallpaperColor(service)
        val initialOverlay = overlaySettings.cachedSettings ?: OverlaySettings()
        val initialBubbleColor = if (initialOverlay.bubbleUseAppColor) initialPalette.effectiveSeed else initialOverlay.bubbleCustomColor
        bubbleView.bubbleColor = initialBubbleColor
        layerView.primaryColor = initialPalette.effectiveSeed
        layerView.aimColor = initialBubbleColor
        popup.hideOnOutsideTap = initialOverlay.hideOnOutsideTap
        MediaProjectionService.stopRecordingAction = ::stopSentenceRecording
        SentenceRecordingControl.startRecordingAction = ::startSentenceRecording
        SentenceRecordingControl.stopRecordingAction = ::stopSentenceRecording
        MediaProjectionHolder.onSystemStopped = {
            if (recordingStartJob?.isActive == true || sentenceRecorder?.isCaptureActive == true) stopSentenceRecording()
        }
        val recordingFailureTracker = RecordingFailureTracker()
        scope.launch {
            sentenceRecorder?.recordingState?.collectLatest { observed ->
                val running = sentenceRecorder.isRecording
                bubbleView.recording = running
                MediaProjectionService.updateRecordingState(running)
                recordingFailureTracker.messageFor(observed)?.let { messageRes ->
                    Toast.makeText(service, messageRes, Toast.LENGTH_LONG).show()
                }
                if (observed is SentenceRecordingState.Failed) {
                    recordingSettings?.setRecordingEnabled(false)
                    if (sentenceRecorder.recordingState.value === observed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        MediaProjectionHolder.stop(service)
                    }
                }
            }
        }
        bubbleView.recording = sentenceRecorder?.isRecording == true
        scope.launch { anki.notes.settings(activeLanguage) }
        scope.launch {
            combine(overlaySettings.settings, appSettings.paletteConfig, wallpaperAccents(service)) { overlay, palette, wallpaperAccent ->
                val themeSeed = palette.withWallpaperColor(wallpaperAccent).effectiveSeed
                val bubbleColor = if (overlay.bubbleUseAppColor) themeSeed else overlay.bubbleCustomColor
                themeSeed to bubbleColor
            }.distinctUntilChanged().collect { (themeSeed, bubbleColor) ->
                layerView.primaryColor = themeSeed
                layerView.aimColor = bubbleColor
                bubbleView.bubbleColor = bubbleColor
            }
        }
        scope.launch { overlaySettings.settings.collect(::applySettings) }
        scope.launch { lookupSources.source.collect(::onLookupSource) }
        scope.launch {
            profiles.active.collect { saved ->
                if (bubbleLanguageWrite?.isActive != true) onActiveLanguage(saved)
            }
        }
        scope.launch {
            profiles.state.collect {
                languages = it
                // The quick languages decide between a glyph and a code.
                showGlyph()
            }
        }
        scope.launch { scanLanguage.flatMapLatest { lookup.settingsUpdates(it) }.collect { scanLength = it.scanLength } }
        scope.launch { scanLanguage.flatMapLatest { pageAppearance.json(it) }.collect { popup.page.setAppearance(it) } }
        // A model chosen in the settings, or one installed or deleted, is loaded before the next scan needs it.
        scope.launch { scanLanguage.flatMapLatest { ocr.deviceModelChanges(it) }.collect { if (onDeviceLoaded) ocr.warmUp(language) } }
        scope.launch {
            combine(translation.settings.settings.map { it.button }, appSettings.offlineMode) { button, offline ->
                button && !offline
            }.distinctUntilChanged().collect { popup.page.setTranslation(it) }
        }
        ai?.let { aiServices ->
            scope.launch {
                combine(
                    aiServices.settings.settings,
                    appSettings.offlineMode,
                    hasSentenceContextFlow,
                    aiMenuRefreshTick,
                ) { aiSettings, offline, hasSentence, _ ->
                    val scenarios = aiServices.availability.availableMenuScenarios(aiSettings, offline, hasSentence)
                    withContext(Dispatchers.IO) {
                        scenarios.mapNotNull { scenario ->
                            val effective = aiSettings.effectiveTarget(scenario.target)
                            val externalApp = aiSettings.resolveExternalApp(effective)
                            val (targetKind, targetLabel, iconUri) = when (effective) {
                                is com.vpr.screenlate.core.ai.AiTargetRef.ExternalApp -> {
                                    val pkg = externalApp?.packageName
                                    if (pkg.isNullOrBlank() || !AiExternalHandoff.isAppInstalled(service, pkg)) {
                                        return@mapNotNull null
                                    }
                                    Triple(
                                        "app",
                                        externalApp.label,
                                        AiExternalHandoff.loadAppIconDataUri(service, pkg, verifyInstalled = false),
                                    )
                                }
                                com.vpr.screenlate.core.ai.AiTargetRef.ShareSheet -> Triple("share", null, null)
                                com.vpr.screenlate.core.ai.AiTargetRef.CopyPrompt -> Triple("copy", null, null)
                                else -> Triple("", null, null)
                            }
                            LookupPage.AiMenuItem(
                                id = scenario.id,
                                title = AiContextHelper.scenarioTitle(service, scenario),
                                targetKind = targetKind,
                                targetLabel = targetLabel,
                                iconDataUri = iconUri,
                            )
                        }
                    }
                }.distinctUntilChanged().collect { popup.page.setAiScenarios(it) }
            }
        }
        scope.launch {
            appSettings.themeMode.collect {
                themeMode = it
                refreshPopup()
            }
        }
        scope.launch {
            appSettings.eInk.collect {
                eInk = it
                bubbleView.eInk = it
                layerView.eInk = it
                refreshPopup()
            }
        }
        scope.launch {
            anki.notes.naminoriTokenVersion.collect {
                hasUsableNaminoriToken = anki.notes.hasUsableNaminoriToken()
            }
        }
        scope.launch {
            scanLanguage.flatMapLatest { lang ->
                anki.notes.languageSettingsFlow(lang).map { lang to it.activeProfileId }.distinctUntilChanged()
            }.collect { next ->
                val previous = lastObservedFlashcardProfile
                lastObservedFlashcardProfile = next
                if (previous != null && previous.first == next.first && previous.second != next.second) {
                    popupNotes.onActiveProfileChanged(next.first)
                }
            }
        }
        var offlineObserved = false
        scope.launch {
            appSettings.offlineMode.collect {
                val changed = offlineObserved && offlineMode != it
                offlineObserved = true
                offlineMode = it
                applySettings(settings)
                if (changed) popupNotes.onOfflineModeChanged()
            }
        }
    }

    fun stop() {
        stopSentenceRecording()
        autoPauseCoordinator.release()
        MediaProjectionService.stopRecordingAction = null
        SentenceRecordingControl.startRecordingAction = null
        SentenceRecordingControl.stopRecordingAction = null
        MediaProjectionHolder.onSystemStopped = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) MediaProjectionHolder.stop(service)
        scanJob?.cancel()
        lookupJob?.cancel()
        popupRefreshJob?.cancel()
        pageStylesJob?.cancel()
        cancelAiPanelJob()
        cancelTranslateJob()
        popupNotes.release()
        sentenceEditorReturnJob?.cancel()
        sentenceEditorReturnJob = null
        sentenceEditorReturning = false
        pendingSentenceReturnReveal = null
        dismissSentenceEditorForced(restoreBubble = false, startReturnWindow = false)
        sentenceOverrides.clear()
        pushedViewDepth = 0
        diagnosticsHud.hide()
        releaseCurrentScanAudioContext()
        mainHandler.removeCallbacksAndMessages(null)
        detachWindows()
        popup.release()
    }

    /**
     * Rotation or a resized window closes the popup and docks the bubble (the dock keeps its side and relative
     * height); other changes such as the system theme only redraw the popup. While touched, the bubble stays under
     * the finger and the current gesture finishes normally.
     */
    fun onConfigurationChanged() {
        textSelection.dismiss()
        cachedPhotoUsableBounds = null
        appLabelCache.clear()
        val screen = screenBounds()
        val resized = screen != lastScreen
        lastScreen = screen
        val editorWasOpen = resized && sentenceEditor.isShowing
        if (editorWasOpen) dismissSentenceEditorForced(restoreBubble = false)
        if (deferredCaptureActive) {
            if (resized) {
                floatingCaptureBar.reclamp()
                if (popup.isAudioEditorActive) popup.relayout(usableBounds(), MAX_POPUP_DP * density)
            }
            return
        }
        if (!attached) return
        if (resized && popupNotes.retainsContext) {
            if (editorWasOpen) restoreBubbleAfterForcedEditorDismiss()
            floatingCaptureBar.reclamp()
            popup.relayout(usableBounds(), MAX_POPUP_DP * density)
            val (cx, cy) = bubbleCenter()
            moveBubbleTo(cx.coerceIn(screen.left + bubbleSize / 2f, screen.right - bubbleSize / 2f),
                cy.coerceIn(screen.top + bubbleSize / 2f, screen.bottom - bubbleSize / 2f))
            return
        }
        if (resized && !touching) {
            dock()
            if (editorWasOpen) restoreBubbleAfterForcedEditorDismiss()
        } else {
            if (editorWasOpen) restoreBubbleAfterForcedEditorDismiss()
            refreshPopup()
        }
    }

    /**
     * The app in the foreground changed; the bubble hides in apps the user excluded. The bubble's menu closes: Home
     * does not take its focus, and its items belong to the screen it was opened on.
     */
    fun onForegroundApp(packageName: String) {
        if (packageName == service.packageName && (sentenceEditor.isShowing || sentenceEditorReturning)) return
        if (packageName == foregroundPackage) return
        val previous = foregroundPackage
        foregroundPackage = packageName
        autoPauseCoordinator.onForegroundApp(packageName)
        if (previous == null) {
            applySettings(settings)
            return
        }
        bubbleMenu.dismiss()
        textSelection.dismiss()
        val editorWasOpen = sentenceEditor.isShowing
        if (editorWasOpen) dismissSentenceEditorForced(restoreBubble = false)
        applySettings(settings)
        if (editorWasOpen && attached && shouldShowBubble()) {
            restoreBubbleAfterForcedEditorDismiss()
        }
    }

    private suspend fun currentForegroundPackage(): String? =
        foregroundPackageProvider() ?: foregroundPackage

    private suspend fun currentVisiblePackages(fallback: String? = null): List<String> =
        visiblePackagesProvider().ifEmpty { listOfNotNull(fallback ?: foregroundPackage) }

    private suspend fun pausePlayerAfterPullOut() {
        autoPauseCoordinator.onPullOutPause()
    }

    private fun shouldShowBubble(): Boolean =
        settings.bubbleVisible && foregroundPackage !in settings.hiddenPackages

    /**
     * The dock glyph follows the switch at once, unless a photo is the source; the scan's language changes with the
     * next scan or the dock.
     */
    private fun onActiveLanguage(new: Language) {
        if (new != activeLanguage) popupNotes.onActiveLanguageChanged(new)
        activeLanguage = new
        showGlyph()
        if (state == State.DOCKED) takeActiveLanguage()
    }

    private fun selectBubbleLanguage(language: Language) {
        val revision = ++bubbleLanguageRevision
        bubbleLanguageWrite?.cancel()
        val previous = activeLanguage
        onActiveLanguage(language)
        bubbleLanguageWrite = scope.launch {
            try {
                profiles.setActive(language)
                val saved = profiles.current().active
                if (bubbleLanguageRevision == revision) onActiveLanguage(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Saving the language selected from the bubble failed", e.redacted())
                if (bubbleLanguageRevision == revision) onActiveLanguage(profiles.cachedState?.active ?: previous)
            }
        }
    }

    /**
     * The active language, or a shown photo's: its text is looked up in the language it was recognized in; its code
     * where a quick language's glyph looks the same. Called for every move of the photo as well, so the bubble is
     * redrawn only when the glyph changes.
     */
    private fun showGlyph() {
        val language = glyphLanguage(lookupSources.source.value, activeLanguage)
        val tag = language.support.languageTag
        if (bubbleView.glyphLanguage != tag) bubbleView.glyphLanguage = tag
        val glyph = bubbleGlyph(language, languages.quick)
        if (bubbleView.glyph != glyph) bubbleView.glyph = glyph
    }

    /** @param warmUp prepare on-device OCR for the language; a scan starting now does that itself. */
    private fun takeActiveLanguage(warmUp: Boolean = true) {
        if (scanLanguage.value == activeLanguage) return
        Log.d(TAG, "Scan language ${activeLanguage.code}")
        dismissSentenceEditorForced(restoreBubble = true)
        sentenceOverrides.clear()
        scanLanguage.value = activeLanguage
        if (warmUp && onDeviceLoaded) scope.launch { ocr.warmUp(activeLanguage) }
    }

    // region Settings and windows

    private fun applySettings(new: OverlaySettings) {
        val previous = settings
        if (settingsApplied && new == previous && offlineMode == appliedOfflineMode && foregroundPackage == appliedForegroundPackage) {
            return
        }
        settingsApplied = true
        appliedOfflineMode = offlineMode
        appliedForegroundPackage = foregroundPackage
        settings = new
        BackgroundDiagnostics.update("overlay_settings") {
            it.copy(textSource = new.textSource.name, ocrMode = new.effectiveOcrEngines(offlineMode).name,
                reduceOcrLoad = new.ocrSaving, hideOnOutsideTap = new.hideOnOutsideTap)
        }
        if (previous.videoAutoPause && !new.videoAutoPause) {
            autoPauseCoordinator.release()
        }
        if (previous.bubbleVisible && !new.bubbleVisible) {
            stopSentenceRecording()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) MediaProjectionHolder.stop(service)
        }
        applyOutsideTapMode()
        if (new.diagnosticsHud != previous.diagnosticsHud) {
            if (new.diagnosticsHud) diagnosticsHud.show() else diagnosticsHud.hide()
        }
        loadOnDevice(new.textSource != TextSource.APP_TEXT_ONLY && new.effectiveOcrEngines(offlineMode) != OcrEngines.CLOUD)
        val show = shouldShowBubble()
        val size = (new.bubbleSizeDp * density).roundToInt()
        if (size != bubbleSize) resizeBubble(size)
        if (show && !attached) attachWindows()
        if (!show && attached && (!externalImageUiActive || !new.bubbleVisible)) {
            detachOverlay(stopRecording = !new.bubbleVisible)
        }
        if (!attached) return
        if (externalImageUiActive) {
            setBubbleVisible(false)
            return
        }
        if (state == State.DOCKED && (previous.dockSide != new.dockSide || previous.dockPosition != new.dockPosition || !previous.bubbleVisible)) {
            placeDocked()
        }
        updateAimVisuals()
    }

    private fun applyOutsideTapMode() {
        if (popup.hideOnOutsideTap == settings.hideOnOutsideTap || popupNotes.pendingToken != null) return
        // The backdrop must be inserted below the popup and bubble. Wait for any attachment operation to retire.
        if (attached) detachOverlay(stopRecording = false)
        popup.hideOnOutsideTap = settings.hideOnOutsideTap
        if (!attached && shouldShowBubble()) attachWindows()
    }

    private fun detachOverlay(stopRecording: Boolean) {
        closeScan()
        autoPauseCoordinator.release()
        detachWindows(stopRecording)
        state = State.DOCKED
    }

    /** Loads the on-device model ahead of the first scan, or frees it while the device does not recognize. */
    private fun loadOnDevice(needed: Boolean) {
        if (needed == onDeviceLoaded) return
        onDeviceLoaded = needed
        if (needed) scope.launch { ocr.warmUp(language) } else ocr.releaseOnDevice()
    }

    /**
     * Window order from bottom to top: highlight layer, popup, bubble; the bubble must never go under the popup. Adds
     * none when the system is already unbinding the service ([OverlayWindows.add]); `onDestroy` follows.
     */
    private fun attachWindows() {
        placeDocked()
        bubbleParams.flags = bubbleParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        bubbleView.visibility = View.VISIBLE
        attached = OverlayWindows.addAll(
            OverlayWindows.Entry({ OverlayWindows.add(windowManager, layerView, layerParams) }, { windowManager.removeView(layerView) }),
            OverlayWindows.Entry(popup::attach, popup::detach),
            OverlayWindows.Entry({ OverlayWindows.add(windowManager, bubbleView, bubbleParams) }, { windowManager.removeView(bubbleView) }),
        )
        if (attached && settings.diagnosticsHud) {
            diagnosticsHud.show()
        }
    }

    private fun detachWindows(stopRecording: Boolean = true) {
        if (!attached) return
        cancelPendingSingleTap()
        try {
            runCatching { diagnosticsHud.hide() }
            runCatching { bubbleMenu.dismiss() }
            runCatching { textSelection.dismiss() }
            sentenceEditorReturnJob?.cancel()
            sentenceEditorReturnJob = null
            sentenceEditorReturning = false
            pendingSentenceReturnReveal = null
            runCatching { dismissSentenceEditorForced(restoreBubble = false, startReturnWindow = false) }
            pushedViewDepth = 0
            // A finger on the bubble gets no up or cancel once its window is gone.
            touching = false
            dockOnRelease = false
            runCatching { windowManager.removeView(bubbleView) }
            runCatching { popup.detach() }
            runCatching { windowManager.removeView(layerView) }
        } finally {
            attached = false
            if (sentenceRecorder?.isCaptureActive == true || recordingStartJob?.isActive == true) {
                if (stopRecording) stopSentenceRecording()
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                runCatching { MediaProjectionHolder.stop(service) }
            }
        }
    }

    private fun setBubbleVisible(visible: Boolean) {
        if (!attached) return
        if (visible) {
            bubbleParams.flags = bubbleParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            bubbleView.visibility = View.VISIBLE
            windowManager.updateViewLayout(bubbleView, bubbleParams)
        } else {
            bubbleParams.flags = bubbleParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            bubbleView.visibility = View.GONE
            windowManager.updateViewLayout(bubbleView, bubbleParams)
        }
    }

    fun startSentenceRecording(language: Language) {
        if (Build.VERSION.SDK_INT < 29 || sentenceRecorder == null) return
        if (sentenceRecorder.isCaptureActive || recordingStartJob?.isActive == true || recordingStopJob?.isActive == true) return
        val previousScan = currentScanAudioContextId
        recordingStartJob = scope.launch {
            if (!checkSentenceAudioSetup(language)) return@launch
            val captureProtection = sentenceRecorder.prepareCapture() ?: run {
                Toast.makeText(service, R.string.overlay_recording_start_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            try {
                val projection = try {
                    MediaProjectionHolder.getOrCreate(service, isRecording = true) { checkSentenceAudioSetup(language) }
                } catch (_: CaptureException.AudioPermissionBlocked) {
                    Log.w(TAG, "Playback capture audio permission permanently denied")
                    SentenceRecordingControl.setAudioPermissionBlocked(true)
                    Toast.makeText(service, R.string.overlay_recording_audio_permission_blocked, Toast.LENGTH_LONG).show()
                    AudioPermissionNotification.show(service)
                    return@launch
                } catch (_: CaptureException) {
                    Log.w(TAG, "Could not start playback capture projection")
                    Toast.makeText(service, R.string.overlay_recording_start_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                SentenceRecordingControl.setAudioPermissionBlocked(false)
                AudioPermissionNotification.cancel(service)
                if (projection == null) {
                    Log.i(TAG, "Sentence recording consent cancelled or denied")
                    return@launch
                }
                var created: AudioRecordSource? = null
                val started = try {
                    withContext(Dispatchers.IO) { created = AudioRecordSource.create(projection) }
                    val source = created
                    created = null
                    source != null && sentenceRecorder.start(source)
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { created?.close() }
                }
                if (!started) {
                    bubbleView.recording = false
                    Toast.makeText(service, R.string.overlay_recording_start_failed, Toast.LENGTH_SHORT).show()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        MediaProjectionHolder.stop(service)
                    }
                    return@launch
                }
                if (currentScanAudioContextId == previousScan) releaseCurrentScanAudioContext(cancelActive = false)
                recordingSettings?.setRecordingEnabled(sentenceRecorder.isRecording)
                if (sentenceRecorder.isRecording && recordingSettings?.claimFirstRecordingGuide() == true) {
                    val opened = OverlayIntents.openSentenceAudioGuide(service)
                    if (opened) {
                        if (state != State.DOCKED) dock(resumeVideo = false)
                    } else {
                        withContext(NonCancellable) { recordingSettings.releaseFirstRecordingGuide() }
                    }
                }
            } finally { captureProtection.close() }
        }
    }

    private suspend fun checkSentenceAudioSetup(language: Language): Boolean {
        return when (val status = anki.notes.sentenceAudioStartStatus(language)) {
            SentenceAudioStartStatus.Ready -> true
            is SentenceAudioStartStatus.AvailableInOtherProfile -> {
                Toast.makeText(
                    service,
                    service.getString(R.string.overlay_sentence_audio_other_profile, status.profileNames.joinToString(", ")),
                    Toast.LENGTH_LONG,
                ).show()
                openSentenceAudioSetup(language)
                false
            }
            is SentenceAudioStartStatus.Broken -> {
                Toast.makeText(service, status.problem.message, Toast.LENGTH_SHORT).show()
                openSentenceAudioSetup(language)
                false
            }
            else -> {
                openSentenceAudioSetup(language)
                false
            }
        }
    }

    private fun openSentenceAudioSetup(language: Language) {
        OverlayIntents.openAnkiSettings(service, language)
        dock(resumeVideo = false)
    }

    private var lookupDeferredByEditor = false

    private fun onAudioEditorVisibilityChanged(active: Boolean) {
        if (active) {
            textSelection.dismiss()
            dismissSentenceEditorForced(restoreBubble = false)
            lookupDeferredByEditor = lookupJob?.isActive == true
            lookupJob?.cancel()
            popupRefreshJob?.cancel()
            cancelAiPanelJob()
            popup.page.closeAiPanel()
            popupNotes.cancelPendingAudio()
            scope.launch(start = CoroutineStart.UNDISPATCHED) { anki.player.stop() }
        }
        setBubbleVisible(!active)
        updateAimVisuals()
        if (!active) {
            if (lookupDeferredByEditor && state != State.DOCKED && !popupDismissed) {
                hit = null
                val (x, y) = aim ?: aimPoint()
                onAim(x, y)
            }
            lookupDeferredByEditor = false
            refreshPopup()
        }
    }

    fun stopSentenceRecording() {
        if (sentenceRecorder == null || recordingStopJob?.isActive == true) return
        recordingStartJob?.cancel()
        recordingStartJob = null
        recordingStopJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                sentenceRecorder.stopPreview()
                sentenceRecorder.stop()
                bubbleView.recording = false
                MediaProjectionService.updateRecordingState(isRecording = false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) MediaProjectionHolder.stop(service)
                recordingSettings?.setRecordingEnabled(false)
            }
        }
    }

    private fun resizeBubble(size: Int) {
        val (cx, cy) = bubbleCenter()
        bubbleSize = size
        bubbleView.diameter = size
        if (state == State.DOCKED) placeDocked() else moveBubbleTo(cx, cy)
    }

    private fun screenBounds(): Box {
        val bounds = WindowMetricsCompat.screenBounds(windowManager)
        return Box(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat())
    }

    /** The screen for the dock: system bars, gesture areas and an open keyboard. */
    private fun dockScreen(): DockPlacement.Screen {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.maximumWindowMetrics
            val bounds = metrics.bounds
            // Only the current metrics tell where a keyboard is.
            val current = windowManager.currentWindowMetrics.windowInsets
            val gestures = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures())
            val keyboard = current.getInsets(WindowInsets.Type.ime()).bottom
            val bars = current.getInsets(WindowInsets.Type.systemBars())
            return DockPlacement.Screen(
                width = bounds.width().toFloat(),
                height = bounds.height().toFloat(),
                usable = usableBounds(metrics),
                gestures = Box(
                    gestures.left.toFloat(),
                    gestures.top.toFloat(),
                    (bounds.width() - gestures.right).toFloat(),
                    (bounds.height() - gestures.bottom).toFloat(),
                ),
                keyboardTop = if (current.isVisible(WindowInsets.Type.ime()) && keyboard > 0) {
                    (bounds.height() - keyboard).toFloat()
                } else {
                    null
                },
                shownBars = buildSet {
                    if (bars.left > 0) add(DockSide.LEFT)
                    if (bars.top > 0) add(DockSide.TOP)
                    if (bars.right > 0) add(DockSide.RIGHT)
                    if (bars.bottom > 0) add(DockSide.BOTTOM)
                },
            )
        }
        val bounds = WindowMetricsCompat.screenBounds(windowManager)
        val usable = usableBounds()
        return DockPlacement.Screen(
            width = bounds.width().toFloat(),
            height = bounds.height().toFloat(),
            usable = usable,
            gestures = usable,
            keyboardTop = null,
            shownBars = buildSet {
                if (usable.left > 0) add(DockSide.LEFT)
                if (usable.top > 0) add(DockSide.TOP)
                if (bounds.height() - usable.bottom > 0) add(DockSide.BOTTOM)
                if (bounds.width() - usable.right > 0) add(DockSide.RIGHT)
            },
        )
    }

    /** Screen area not covered by system bars or the display cutout. */
    private fun usableBounds(metrics: WindowMetrics? = null): Box {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val m = metrics ?: windowManager.maximumWindowMetrics
            val bounds = m.bounds
            val insets = m.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return Box(
                insets.left.toFloat(),
                insets.top.toFloat(),
                (bounds.width() - insets.right).toFloat(),
                (bounds.height() - insets.bottom).toFloat(),
            )
        }
        val bounds = WindowMetricsCompat.screenBounds(windowManager)
        val insets = WindowMetricsCompat.systemBarInsets(service, windowManager)
        return Box(
            insets.left.toFloat(),
            insets.top.toFloat(),
            (bounds.width() - insets.right).toFloat(),
            (bounds.height() - insets.bottom).toFloat(),
        )
    }

    // endregion

    // region Bubble position and state

    /** The disc's center: where the bubble goes, even while its window is still on the way there. */
    private fun bubbleCenter(): Pair<Float, Float> = bubbleWindow.target.let { it.centerX to it.centerY }

    private fun bubbleBox(): Box {
        val (cx, cy) = bubbleCenter()
        return Box.fromCenter(cx, cy, bubbleSize.toFloat(), bubbleSize.toFloat())
    }

    private fun moveBubbleTo(centerX: Float, centerY: Float) {
        val window = DockPlacement.Window(
            (centerX - bubbleSize / 2f).roundToInt(),
            (centerY - bubbleSize / 2f).roundToInt(),
            bubbleSize,
            bubbleSize,
        )
        bubbleWindow.moveTo(BubbleFrame(window, centerX, centerY, shown = null))
    }

    /** @param position along the dock's edge; the saved one by default. */
    private fun placeDocked(position: Float = settings.dockPosition, screen: DockPlacement.Screen? = null) {
        bubbleView.dockSide = settings.dockSide
        bubbleView.docked = true
        val window = DockPlacement.window(settings.dockSide, position, bubbleSize, screen ?: dockScreen())
        val (cx, cy) = DockPlacement.center(window, bubbleSize, settings.dockSide)
        val shown = Box(
            window.x.toFloat(),
            window.y.toFloat(),
            (window.x + window.width).toFloat(),
            (window.y + window.height).toFloat(),
        )
        bubbleWindow.moveTo(BubbleFrame(window, cx, cy, shown))
    }

    /** One step of [bubbleWindow]: the window's place and size, and where the disc goes in it. */
    private fun showBubbleFrame(frame: BubbleFrame) {
        val window = frame.window
        val x = window.x.toFloat()
        val y = window.y.toFloat()
        bubbleView.place(
            frame.centerX - x,
            frame.centerY - y,
            frame.shown?.let { RectF(it.left - x, it.top - y, it.right - x, it.bottom - y) },
        )
        val params = bubbleParams
        if (params.x == window.x && params.y == window.y && params.width == window.width && params.height == window.height) {
            return
        }
        params.x = window.x
        params.y = window.y
        params.width = window.width
        params.height = window.height
        if (attached) windowManager.updateViewLayout(bubbleView, params)
    }

    /**
     * The windows on the screen changed: a keyboard may have opened or closed, or a fullscreen app hidden or shown
     * the bars, which moves the dock. Not while the bubble is touched: it would jump under the finger.
     */
    fun onWindowsChanged(structuralChange: Boolean = true) {
        cachedPhotoUsableBounds = null
        autoPauseCoordinator.onWindowsChanged(structuralChange)
        if (attached && state == State.DOCKED && !touching) placeDocked()
    }

    /** The user closed the popup: it stays closed until the bubble moves or scans again. */
    private fun dismissPopup() {
        closePopup()
        popupNotes.onPopupForceClosed()
        popupDismissed = true
    }

    /**
     * Closes the popup only: the bubble stays where it is and keeps the OCR result, so aiming again looks up
     * at once, the same word included.
     */
    private fun closePopup() {
        val editorWasOpen = sentenceEditor.isShowing
        if (editorWasOpen) dismissSentenceEditorForced(restoreBubble = false)
        pushedViewDepth = 0
        lookupJob?.cancel()
        lookupJob = null
        cancelAiPanelJob()
        cancelTranslateJob()
        popup.hide()
        popupNotes.onResultsHidden()
        popupNotes.translationSession.clear()
        layerView.setWordBoxes(emptyList())
        setShownLookup(null)
        hapticWord = null
        hit = null
        if (editorWasOpen) restoreBubbleAfterForcedEditorDismiss()
    }

    /**
     * Returns the bubble to the dock, closing the popup and dropping the OCR result.
     *
     * @param atCurrentPlace dock where the bubble is now along the edge (when dragged into the dock) instead of the
     *   saved place.
     */
    private fun dock(side: DockSide = settings.dockSide, atCurrentPlace: Boolean = false, resumeVideo: Boolean = true) {
        val wasFloating = state != State.DOCKED
        if (wasFloating) Log.d(TAG, "Bubble docked")
        state = State.DOCKED
        BackgroundDiagnostics.update("bubble_docked") { it.copy(docked = true) }
        dockOnRelease = false
        closeScan()
        if (wasFloating) {
            autoPauseCoordinator.onDock(resumeVideo)
        }
        takeActiveLanguage()
        haptic()
        val position = if (atCurrentPlace) {
            val (cx, cy) = bubbleCenter()
            DockPlacement.position(side, cx, cy, dockScreen())
        } else {
            settings.dockPosition
        }
        saveDock(side, position)
        placeDocked()
    }

    private fun saveDock(side: DockSide, position: Float) {
        if (side == settings.dockSide && position == settings.dockPosition) return
        settings = settings.copy(dockSide = side, dockPosition = position)
        scope.launch { overlaySettings.setDock(side, position) }
    }

    /**
     * Drops the scan and everything shown for it: popup, highlights and an open crop editor. A note already being added
     * still finishes.
     */
    private fun closeScan() {
        cancelPendingSingleTap()
        bubbleMenu.dismiss()
        textSelection.dismiss()
        val editorWasOpen = sentenceEditor.isShowing
        if (editorWasOpen) dismissSentenceEditorForced(restoreBubble = false)
        pushedViewDepth = 0
        resetScan()
        popup.hide()
        popupNotes.onClosed()
        releaseCurrentScanAudioContext()
        layerView.concealed = false
        layerView.clearAll()
        bubbleView.showCenterDot = false
        if (editorWasOpen) restoreBubbleAfterForcedEditorDismiss()
    }

    private fun aimPoint(): Pair<Float, Float> {
        val (cx, cy) = bubbleCenter()
        return when (settings.aimMode) {
            AimMode.ABOVE_FINGER -> cx to cy - (bubbleSize / 2f + AIM_GAP_DP * density)
            AimMode.BUBBLE_CENTER -> cx to cy
            AimMode.BELOW_FINGER -> cx to cy + (bubbleSize / 2f + AIM_GAP_DP * density)
        }
    }

    private fun updateAimVisuals() {
        if (state == State.DOCKED || textSelection.isShowing || sentenceEditor.isShowing ||
            popup.isSentenceEditorActive || popup.isAudioEditorActive
        ) {
            layerView.clearAim()
            bubbleView.showCenterDot = false
            return
        }
        bubbleView.showCenterDot = settings.aimMode == AimMode.BUBBLE_CENTER
        val (x, y) = aimPoint()
        if (settings.aimMode != AimMode.BUBBLE_CENTER) layerView.setAim(x, y) else layerView.clearAim()
    }

    // endregion

    // region Gestures

    private fun cancelPendingSingleTap() {
        pendingSingleTap?.let(mainHandler::removeCallbacks)
        pendingSingleTap = null
    }

    private fun startDrag(fromDock: Boolean) {
        cancelPendingSingleTap()
        if (fromDock) Log.d(TAG, "Bubble pulled out")
        state = State.DRAGGING
        BackgroundDiagnostics.update("bubble_pulled_out") { it.copy(docked = false) }
        bubbleView.docked = false
        if (fromDock) {
            haptic()
            popup.hide()
            startScan(flashLines = false, fromDock = true)
        }
        updateAimVisuals()
    }

    private fun dragTo(centerX: Float, centerY: Float) {
        moveBubbleTo(centerX, centerY)
        updateAimVisuals()
        val (x, y) = aimPoint()
        onAim(x, y, moving = true)
    }

    /** Docks at the edge the bubble was dropped at ([DockPlacement.edgeAt]), otherwise leaves it floating. */
    private fun endDrag(fingerX: Float, fingerY: Float) {
        val screen = screenBounds()
        val (centerX, centerY) = bubbleCenter()
        val edge = DockPlacement.edgeAt(
            fingerX = fingerX,
            fingerY = fingerY,
            centerX = centerX,
            centerY = centerY,
            width = screen.width,
            height = screen.height,
            zone = DOCK_ZONE_DP * density,
            topBottom = settings.dockTopBottom,
        )
        if (edge != null) {
            dock(edge, atCurrentPlace = true)
        } else {
            state = State.FLOATING
            popupNotes.onAimSettled()
        }
    }

    private fun onTap() {
        if (state != State.FLOATING) return
        val pending = pendingSingleTap
        if (pending != null) {
            mainHandler.removeCallbacks(pending)
            pendingSingleTap = null
            toggleAimMode()
            return
        }
        val single = Runnable {
            pendingSingleTap = null
            startScan(flashLines = true)
        }
        pendingSingleTap = single
        mainHandler.postDelayed(single, ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    /**
     * Holding the bubble: scan, copy the paragraph under the aim or select recognized text,
     * or open the app, unless the app is in front already; with several quick languages ([LanguageProfilesState.quick]),
     * flags switch the active one, which the next scan takes. Over a photo there are no flags: its text keeps the
     * language it was recognized in. A menu without items does not open.
     */
    private fun showBubbleMenu() {
        cancelPendingSingleTap()
        val activeSource = scanSource ?: lookupSources.source.value
        val content = bubbleMenuContent(activeSource)
        val locale = service.resources.configuration.locales[0]
        val shown = languages.quick.takeIf { it.size > 1 && activeSource !is LookupSource.Photo }.orEmpty()
        val codes = FlagCodes(languages)
        val chips = shown.map { language ->
            val flag = if (eInk) null else Flags.of(languages, language)
            BubbleMenu.Chip(
                name = language.displayName(locale),
                code = Flags.code(language),
                flag = flag,
                selected = language == activeLanguage,
                coded = flag != null && codes.coded(language),
            ) {
                if (language != activeLanguage) {
                    Log.d(TAG, "Active language ${language.code} from the bubble menu")
                    selectBubbleLanguage(language)
                }
            }
        }
        if (content.items.isEmpty() && chips.isEmpty() && content.profileSelector == null) return
        haptic()
        bubbleMenu.show(
            content.items,
            bubbleBox(),
            usableBounds(),
            dark = isDarkTheme(),
            eInk = eInk,
            chips = chips,
            profileSelector = content.profileSelector,
            avoidAnchorHorizontally = state == State.DOCKED && !settings.dockSide.horizontal,
        )
    }

    private fun bubbleMenuContent(activeSource: LookupSource): BubbleMenu.Content {
        // The docked bubble has no aim, and its scan is not shown.
        val photo = scanSource as? LookupSource.Photo
        val storedPhotoText = photoLayout?.takeIf { photo != null && it.first == (photo.documentId to photo.revision) }?.second
        val layout = (layout ?: storedPhotoText).takeUnless { state == State.DOCKED }
        val paragraph = if (layout == null) "" else {
            val (x, y) = aim ?: aimPoint()
            val aimed = layout.hitTest(frame, x, y, HIT_TOLERANCE_DP * density)
            val shown = shownLookup?.takeIf { popup.isShowing }?.let { view ->
                val start = view.start ?: return@let null
                (view.layout ?: return@let null) to start
            }
            CopyMenuText.paragraph(layout, aimed, shown)
        }
        val inApp = foregroundPackage == service.packageName || activeSource is LookupSource.Photo
        val flashcardLanguage = when (activeSource) {
            is LookupSource.Photo -> glyphLanguage(activeSource, activeLanguage)
            else -> if (scanSource == null) activeLanguage else language
        }
        val flashcardSettings = anki.notes.cachedLanguageSettings(flashcardLanguage)
        val activeFlashcardProfile = flashcardSettings?.activeProfile
        val offline = appSettings.cachedOfflineMode ?: true
        val items = buildList {
            if (state == State.FLOATING) {
                add(BubbleMenu.Item(service.getString(R.string.overlay_menu_scan)) { startScan(flashLines = true) })
            }
            if (paragraph.isNotEmpty()) add(BubbleMenu.Item(service.getString(R.string.overlay_copy_paragraph)) { copyText(paragraph) })
            if (layout != null && layout.paragraphs.any { it.isNotEmpty() }) {
                add(BubbleMenu.Item(service.getString(R.string.overlay_select_text)) { openTextSelection(layout) })
            }
            val naminoriReadyForShortcut = activeFlashcardProfile?.kind == FlashcardProfileKind.NAMINORI &&
                activeFlashcardProfile.configured &&
                hasUsableNaminoriToken
            val hasNaminoriApp = if (naminoriReadyForShortcut) {
                runCatching {
                    service.packageManager.getLaunchIntentForPackage(NaminoriClient.NAMINORI_PACKAGE) != null
                }.getOrDefault(false)
            } else {
                false
            }
            when (
                resolveBubbleFlashcardShortcut(
                    activeProfile = activeFlashcardProfile,
                    hasLastAnkiNote = anki.notes.cachedLastSavedNoteId() != null,
                    hasNaminoriToken = hasUsableNaminoriToken,
                    hasNaminoriApp = hasNaminoriApp,
                    offline = offline,
                )
            ) {
                BubbleFlashcardShortcut.LAST_ANKI_NOTE -> {
                    add(BubbleMenu.Item(service.getString(R.string.overlay_menu_last_anki_note), ::openLastAnkiNote))
                }
                BubbleFlashcardShortcut.OPEN_NAMINORI_APP -> {
                    add(BubbleMenu.Item(service.getString(R.string.overlay_open_in_naminori), ::openNaminori))
                }
                BubbleFlashcardShortcut.OPEN_NAMINORI_WEB -> {
                    add(BubbleMenu.Item(service.getString(R.string.overlay_open_on_naminori_web), ::openNaminori))
                }
                BubbleFlashcardShortcut.NONE -> Unit
            }
            if (Build.VERSION.SDK_INT >= 29 && activeSource !is LookupSource.Photo && sentenceRecorder != null) {
                val recordingLanguage = activeLanguage
                val hasField = anki.notes.cachedUsesMarker(recordingLanguage, FieldTemplate.SENTENCE_AUDIO)
                val guideAction = BubbleMenu.TrailingAction(
                    icon = R.drawable.ic_help_outline,
                    contentDescription = service.getString(R.string.overlay_menu_recording_guide),
                ) {
                    OverlayIntents.openSentenceAudioGuide(service, firstStart = false)
                    dock(resumeVideo = false)
                }
                if (sentenceRecorder.isRecording) {
                    add(BubbleMenu.Item(service.getString(R.string.overlay_menu_recording_stop), trailing = guideAction, onClick = ::stopSentenceRecording))
                } else if (hasField != false) {
                    add(BubbleMenu.Item(service.getString(R.string.overlay_menu_recording_start), trailing = guideAction) {
                        startSentenceRecording(recordingLanguage)
                    })
                }
                if (hasField == false) {
                    val setupTrailing = if (sentenceRecorder.isRecording) null else guideAction
                    add(BubbleMenu.Item(service.getString(R.string.overlay_menu_recording_setup), trailing = setupTrailing) {
                        openSentenceAudioSetup(recordingLanguage)
                    })
                }
            }
            if (!inApp) add(BubbleMenu.Item(service.getString(R.string.overlay_menu_open_app), ::openApp))
        }
        val configuredProfiles = flashcardSettings?.profiles.orEmpty().filter { it.configured }
        val profileSelector = if (configuredProfiles.size >= 2) {
            val activeProfile = flashcardSettings?.activeProfile ?: configuredProfiles.first()
            val options = configuredProfiles.map { profile ->
                val subtitle = when (profile.kind) {
                    FlashcardProfileKind.ANKI -> listOfNotNull(profile.deckName, profile.modelName)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifEmpty { "AnkiDroid" }
                    FlashcardProfileKind.NAMINORI -> profile.naminori.deckName?.takeIf { it.isNotBlank() }
                        ?.let { "Naminori · $it" }
                        ?: "Naminori"
                }
                BubbleMenu.ProfileOption(
                    id = profile.id,
                    name = profile.displayName(),
                    subtitle = subtitle,
                    selected = profile.id == activeProfile.id,
                    warning = profile.kind == FlashcardProfileKind.NAMINORI && offline,
                )
            }
            BubbleMenu.ProfileSelector(
                label = service.getString(R.string.overlay_menu_flashcards_profile),
                expandContentDescription = service.getString(R.string.overlay_menu_profiles_expand),
                collapseContentDescription = service.getString(R.string.overlay_menu_profiles_collapse),
                options = options,
            ) { profileId, onSaved ->
                scope.launch {
                    try {
                        anki.notes.setActiveProfile(flashcardLanguage, profileId)
                    } catch (error: java.io.IOException) {
                        Log.w(TAG, "Could not switch flashcard profile", error)
                        onSaved(null)
                        return@launch
                    }
                    val actualId = anki.notes.cachedActiveProfile(flashcardLanguage)?.id
                    if (flashcardLanguage == scanLanguage.value && lastObservedFlashcardProfile != flashcardLanguage to actualId) {
                        lastObservedFlashcardProfile = flashcardLanguage to actualId
                        popupNotes.onActiveProfileChanged(flashcardLanguage)
                    }
                    val content = if (bubbleMenu.isProfileMenuOpen) {
                        bubbleMenuContent(scanSource ?: lookupSources.source.value)
                    } else {
                        null
                    }
                    onSaved(content)
                }
            }
        } else {
            null
        }
        return BubbleMenu.Content(items, profileSelector)
    }

    private fun openLastAnkiNote() {
        scope.launch {
            val id = try {
                anki.notes.lastSavedNoteId()
            } catch (_: java.io.IOException) {
                anki.notes.cachedLastSavedNoteId()
            }
            if (id == null) {
                Toast.makeText(service, R.string.overlay_last_anki_note_missing, Toast.LENGTH_SHORT).show()
            } else if (anki.ankiDroid.noteExists(id) == false) {
                runCatching { anki.notes.forgetSavedNote(id) }
                Toast.makeText(service, R.string.overlay_last_anki_note_missing, Toast.LENGTH_SHORT).show()
            } else if (anki.ankiDroid.browseNotes(listOf(id))) {
                dock(resumeVideo = false)
            } else {
                Toast.makeText(service, R.string.anki_not_installed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openNaminori() {
        val launch = runCatching {
            service.packageManager.getLaunchIntentForPackage(NaminoriClient.NAMINORI_PACKAGE)
        }.getOrNull()
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { service.startActivity(launch) }
                .onSuccess { dock(resumeVideo = false) }
        } else if (!(appSettings.cachedOfflineMode ?: true)) {
            val intent = Intent(Intent.ACTION_VIEW, NaminoriClient.NAMINORI_DECKS_WEB_URL.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { service.startActivity(intent) }
                .onSuccess { dock(resumeVideo = false) }
        } else {
            Toast.makeText(service, R.string.overlay_naminori_open_offline, Toast.LENGTH_SHORT).show()
        }
    }

    /** Brings the app to the front as the launcher does; the bubble docks so it does not hang over the app. */
    private fun openApp() {
        OverlayIntents.openApp(service)
        dock(resumeVideo = false)
    }

    private fun openTextSelection(layout: TextLayout) {
        dismissSentenceEditorForced(restoreBubble = false)
        val model = TextSelectionModel.from(layout, frame, frame.clip, Locale.forLanguageTag(language.support.languageTag))
        if (model.chars.isEmpty()) return
        val shown = textSelection.show(
            model, usableBounds(), layerView.primaryColor, isDarkTheme(), eInk, settings.haptics,
            onCopy = ::copyText,
            onShare = ::shareText,
            onDismiss = {
                if (attached && !deferredCaptureActive && !popup.isAudioEditorActive) {
                    setBubbleVisible(true)
                    updateAimVisuals()
                }
            },
        )
        if (!shown) return
        closePopup()
        popupDismissed = true
        bandTimer?.cancel()
        layerView.concealed = false
        layerView.clearAll()
        bubbleView.showCenterDot = false
        setBubbleVisible(false)
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { service.startActivity(chooser) }.onFailure { Log.w(TAG, "System share sheet failed", it.redacted()) }
    }

    private fun copyText(text: String) {
        Log.d(TAG, "Copied ${text.length} characters from the bubble menu")
        PageState.copy(service, text)
        // Android 13 and later show what was copied themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(service, R.string.overlay_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleAimMode() {
        val next = settings.nextAimMode()
        settings = settings.copy(aimMode = next)
        haptic()
        updateAimVisuals()
        val (x, y) = aimPoint()
        onAim(x, y, moving = true)
        scope.launch { overlaySettings.setAimMode(next) }
    }

    private inner class BubbleTouchListener : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var grabDx = 0f
        private var grabDy = 0f
        private var moved = false
        private var alongDock = false
        private var held = false
        private var pulledOut = false
        private var lastX = 0f
        private var lastY = 0f

        /** The screen when a touch on the docked bubble started; moving the dock along its edge places it there. */
        private var screenAtDown: DockPlacement.Screen? = null
        private fun pullOut() {
            pulledOut = true
            startDrag(fromDock = true)
        }

        private val hold = Runnable {
            held = true
            showBubbleMenu()
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    prepareScan()
                    downX = event.rawX
                    downY = event.rawY
                    lastX = downX
                    lastY = downY
                    screenAtDown = if (state == State.DOCKED) dockScreen() else null
                    val (cx, cy) = bubbleCenter()
                    grabDx = event.rawX - cx
                    grabDy = event.rawY - cy
                    moved = false
                    alongDock = false
                    held = false
                    pulledOut = false
                    // A move before the hold time pulls the docked bubble out or moves its dock instead.
                    if (state == State.FLOATING || state == State.DOCKED) {
                        mainHandler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!moved && !held && hypot(dx, dy) > touchSlop) {
                        mainHandler.removeCallbacks(hold)
                        moved = true
                        if (state == State.DOCKED) {
                            val awayFromEdge = when (settings.dockSide) {
                                DockSide.LEFT -> dx > 0
                                DockSide.RIGHT -> dx < 0
                                DockSide.TOP -> dy > 0
                                DockSide.BOTTOM -> dy < 0
                            }
                            val (along, across) = if (settings.dockSide.horizontal) dx to dy else dy to dx
                            // Pulling out is the main gesture: only a move clearly along the edge moves the dock instead.
                            val alongEdge = abs(along) > abs(across) * ALONG_DOCK_RATIO || !awayFromEdge
                            if (alongEdge) alongDock = true else pullOut()
                        } else {
                            startDrag(fromDock = false)
                        }
                    }
                    // Moving along the edge repositions the dock; pulling away from the edge undocks, even mid-gesture.
                    if (alongDock) {
                        val pulledAway = when (settings.dockSide) {
                            DockSide.LEFT -> dx
                            DockSide.RIGHT -> -dx
                            DockSide.TOP -> dy
                            DockSide.BOTTOM -> -dy
                        }
                        if (pulledAway > UNDOCK_DISTANCE_DP * density) {
                            alongDock = false
                            pullOut()
                        }
                    }
                    if (moved) {
                        val screen = screenAtDown
                        if (alongDock && screen != null) {
                            val x = event.rawX - grabDx
                            val y = event.rawY - grabDy
                            placeDocked(DockPlacement.position(settings.dockSide, x, y, screen), screen)
                        } else {
                            dragTo(event.rawX - grabDx, event.rawY - grabDy)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touching = false
                    stopDiagnostics.bubbleTouchEnded(SystemClock.elapsedRealtime())
                    // A cancelled touch must not open the menu later.
                    mainHandler.removeCallbacks(hold)
                    val screen = screenAtDown
                    screenAtDown = null
                    // The system cancels a touch it takes for its own gesture, such as a swipe from the screen's edge.
                    // The cancel's position is not where the finger was, and the user did not mean to move the bubble.
                    val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                    if (cancelled) {
                        Log.d(TAG, "Bubble touch cancelled")
                    } else {
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                    when {
                        held -> Unit
                        !moved -> if (!cancelled) {
                            view.performClick()
                            onTap()
                        }
                        alongDock && screen != null -> if (!cancelled) {
                            val (cx, cy) = bubbleCenter()
                            saveDock(settings.dockSide, DockPlacement.position(settings.dockSide, cx, cy, screen))
                        }
                        cancelled && pulledOut -> dock()
                        else -> endDrag(lastX, lastY)
                    }
                    if (dockOnRelease) {
                        dockOnRelease = false
                        if (state != State.DOCKED) dock()
                    }
                    // Back to the saved place after a cancelled move; a keyboard may also have changed during the touch.
                    if (state == State.DOCKED) placeDocked()
                }
            }
            return true
        }
    }

    // endregion

    // region Scanning and lookup

    private fun resetScan() {
        BackgroundDiagnostics.update("scan_closed") { it.copy(scanOpen = false) }
        ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
        scanId++
        dismissSentenceEditorForced(restoreBubble = false)
        sentenceOverrides.clear()
        pushedViewDepth = 0
        scanJob?.cancel()
        scanJob = null
        bandTimer?.cancel()
        bandJobs.forEach { it.cancel() }
        bandJobs.clear()
        requestedBands.clear()
        layout = null
        ocrFinal = false
        ocrEngine = null
        ocrOffline = false
        lensError = null
        hit = null
        popupDismissed = false
        lookupJob?.cancel()
        lookupJob = null
        cancelAiPanelJob()
        cancelTranslateJob()
        setShownLookup(null)
        hapticWord = null
        // A note still using the screenshot keeps it until it is done.
        screenshot?.release()
        screenshot = null
        screenshotSkipped = false
        bubbleView.loading = false
        cancelPendingSingleTap()
        scanSource = null
        cachedPhotoUsableBounds = null
    }

    /**
     * A touch on the bubble may start a scan: Lens opens its connection meanwhile when the scan would ask it. Only
     * for the screen: a photo's text is stored.
     */
    private fun prepareScan() {
        if (settings.textSource != TextSource.APP_TEXT_ONLY && effectiveOcrEngines != OcrEngines.DEVICE) screenReads.prepareCloud()
    }

    /** Reads the lookup source of this moment: the screen, a photo's stored text, or nothing on the Camera page. */
    private fun startScan(flashLines: Boolean, fromDock: Boolean = false) {
        if (!attached || service.getSystemService(PowerManager::class.java)?.isInteractive == false) return
        aiMenuRefreshTick.value += 1
        if (popupNotes.retainsContext) {
            val token = popupNotes.pendingToken ?: return
            val intent = { startScan(flashLines, fromDock) }
            val items = mutableListOf<BubbleMenu.Item>()
            if (popupNotes.canFinish) items += BubbleMenu.Item(service.getString(R.string.audio_scan_finish)) {
                if (!popupNotes.finishForScan(token, intent)) intent()
            }
            items += BubbleMenu.Item(service.getString(R.string.audio_scan_discard)) {
                if (!popupNotes.cancelForScan(token, intent)) intent()
            }
            items += BubbleMenu.Item(service.getString(R.string.audio_editor_keep_editing)) { popupNotes.keepEditing(token) }
            bubbleMenu.show(items, popup.bounds ?: bubbleBox(), usableBounds(), dark = isDarkTheme(), eInk = eInk)
            return
        }
        stopDiagnostics.scanStarted(SystemClock.elapsedRealtime())
        // The old popup's word belongs to the old screen; ➕ there would take its sentence from the new scan.
        closePopup()
        resetScan()
        popupNotes.onClosed()
        BackgroundDiagnostics.update("scan_started") { it.copy(scanOpen = true, scanSequence = it.scanSequence + 1) }
        ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.SCANNING)
        takeActiveLanguage(warmUp = false)
        val source = lookupSources.source.value
        scanSource = source
        when (source) {
            is LookupSource.Screen -> scanScreen(source.generation, flashLines, fromDock)
            is LookupSource.Photo -> attachPhoto(source, flashLines)
            is LookupSource.NoText -> {
                bubbleView.loading = source.recognizing
                Log.d(TAG, "Nothing to read on the Camera page")
                ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
            }
        }
    }

    private fun scanScreen(generation: Long, flashLines: Boolean, fromDock: Boolean) {
        Log.d(TAG, "Scan started (${if (flashLines) "tap" else "pull-out"}, text source ${settings.textSource})")
        loadDictionaryStyles()
        bubbleView.loading = true
        releaseCurrentScanAudioContext()
        scanJob = scope.launch {
            BackgroundDiagnostics.update("recognition_started") { it.copy(recognitionJobs = it.recognitionJobs + 1) }
            try {
                val ready = installation.current(language)
                if (!ready.scanReady) {
                    if (ready.needsDeviceModel && settings.textSource == TextSource.APP_TEXT) {
                        reserveScanAudio(generation)
                        val appPage = screenReads.readAppText(generation)
                        if (!screenReads.isOpen(generation)) {
                            releaseCurrentScanAudioContext()
                            return@launch
                        }
                        if (appPage != null && appPage.paragraphs.isNotEmpty()) {
                            if (fromDock) pausePlayerAfterPullOut()
                            screenshotSkipped = true
                            popup.page.prepare()
                            onPage(page = appPage, final = true, lensError = null, flashLines = flashLines)
                            return@launch
                        }
                    }
                    ocrFinal = true
                    bubbleView.loading = false
                    releaseCurrentScanAudioContext()
                    showMessage(ready.message(service, scanning = true), installation = !ready.needsDeviceModel, ocrModels = ready.needsDeviceModel)
                    return@launch
                }
                if (settings.textSource == TextSource.APP_TEXT_ONLY) {
                    screenshotSkipped = true
                    popup.page.prepare()
                    readAppTextOnly(generation, flashLines, fromDock)
                    return@launch
                }
                val started = SystemClock.elapsedRealtime()
                // App text is exact and works in windows that forbid screenshots. It needs no screenshot, so it is read
                // while the screen is captured and shown as soon as it is there. OCR still runs to add the text the app
                // does not expose, such as text in images.
                reserveScanAudio(generation)
                val appTextRead = async { if (settings.textSource != TextSource.SCREEN) screenReads.readAppText(generation) else null }
                var captureError: CaptureException? = null
                val captured = try {
                    screenReads.capture(generation)
                } catch (e: CaptureException) {
                    captureError = e
                    null
                } catch (_: SourceChangedException) {
                    // The scan closes with the source change.
                    releaseCurrentScanAudioContext()
                    return@launch
                }
                // Neither source waits for the other: whichever arrives is shown, merged with what the other has so far.
                var appText: OcrPage? = null
                var recognized: Recognized? = null
                fun show(flash: Boolean) {
                    val ocrPage = recognized?.page
                    val page = if (ocrPage == null) appText ?: return else appText?.withMissingFrom(ocrPage) ?: ocrPage
                    onPage(
                        page = page,
                        final = recognized?.final ?: (captured == null),
                        lensError = recognized?.lensError,
                        flashLines = flash,
                    )
                }
                launch {
                    appText = appTextRead.await() ?: return@launch
                    show(flashLines)
                }
                if (captured == null) {
                    val read = appTextRead.await()
                    if (read == null) {
                        releaseCurrentScanAudioContext()
                        if (captureError is CaptureException.ConsentDenied) {
                            ocrFinal = true
                            bubbleView.loading = false
                        } else {
                            showScanError(
                                if (captureError is CaptureException.SecureWindow) R.string.overlay_error_secure else R.string.overlay_error_capture,
                            )
                        }
                    } else if (fromDock && read.paragraphs.isNotEmpty()) {
                        pausePlayerAfterPullOut()
                    }
                    return@launch
                }
                if (fromDock) pausePlayerAfterPullOut()
                // Kept for {screenshot} and small-text bands until the next scan or docking; recognition holds it as well.
                val shot = SharedScreenshot(captured).also { screenshot = it }
                shot.retain()
                // A page the system reclaimed loads again while the screen is read. Creating it holds up the main thread
                // for most of a second, so it waits until the recognition runs on its workers: before the capture it would
                // delay the screenshot, right after it the recognition.
                launch {
                    delay(PAGE_CREATION_DELAY_MS)
                    popup.page.prepare()
                }
                var scanFailed = false
                try {
                    ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.OCR)
                    ocr.recognize(captured.bitmap, language, ocrOptions(), focus = { scanFocus(captured) })
                        .catch { error ->
                            if (error is CancellationException) throw error
                            scanFailed = true
                            bubbleView.loading = false
                            recognized = Recognized(page = null, final = true, lensError = error)
                            if (appTextRead.await() != null) {
                                show(flash = false)
                            } else if (error is NoDeviceOcrException) {
                                ocrFinal = true
                                releaseCurrentScanAudioContext()
                                showMessage(service.getString(noDeviceOcrMessageRes(offlineMode)), ocrModels = true)
                            } else {
                                // Offline fails the scan only while the device does not recognize; a cloud-only scan says why
                                // the cloud failed.
                                if (shownLookup == null) releaseCurrentScanAudioContext()
                                val deviceReads = ocr.deviceReads(language)
                                showScanError(
                                    when {
                                        error is OfflineException && !deviceReads ->
                                            service.getString(R.string.overlay_error_offline_no_device)
                                        error is OfflineException -> service.getString(R.string.overlay_error_offline)
                                        effectiveOcrEngines == OcrEngines.CLOUD || !deviceReads -> cloudErrorReason(error)
                                        else -> service.getString(R.string.overlay_error_ocr)
                                    },
                                )
                            }
                        }
                        .collect { update ->
                            logUpdate(update, SystemClock.elapsedRealtime() - started)
                            recognized = Recognized(
                                page = update.page.offset(captured.left.toFloat(), captured.top.toFloat()),
                                final = update is OcrUpdate.Final,
                                lensError = (update as? OcrUpdate.Final)?.lensError,
                            )
                            // Around app text, the lines OCR adds (text in images) flash as well.
                            show(flashLines)
                        }
                } finally {
                    shot.release()
                }
                if (!ocrFinal) {
                    // Recognition failed without a final page: nothing more will come, and what is shown stays.
                    ocrFinal = true
                    bubbleView.loading = false
                    refreshPopup()
                }
                if (shouldRefineAllBands(scanFailed, recognized?.page != null, smallText())) {
                    ScreenBands.of(captured.bitmap.width, captured.bitmap.height).indices.forEach { refineBand(shot, it) }
                }
        } finally {
            BackgroundDiagnostics.update("recognition_finished") { it.copy(recognitionJobs = it.recognitionJobs - 1) }
            ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
        }
    }
}

    /** No screenshot and no recognition: only the app's own text, for weak devices and e-ink readers. */
    private suspend fun readAppTextOnly(generation: Long, flashLines: Boolean, fromDock: Boolean) {
        val reservedId = reserveScanAudio(generation)
        val page = screenReads.readAppText(generation)
        if (!screenReads.isOpen(generation)) {
            if (reservedId != null && currentScanAudioContextId == reservedId) releaseCurrentScanAudioContext()
            return
        }
        bubbleView.loading = false
        if (page == null || page.paragraphs.isEmpty()) {
            releaseCurrentScanAudioContext()
            showScanError(R.string.overlay_no_app_text)
            return
        }
        if (fromDock) pausePlayerAfterPullOut()
        onPage(page = page, final = true, lensError = null, flashLines = flashLines)
    }

    private suspend fun reserveScanAudio(generation: Long): AudioContextId? {
        if (screenReads.isOpen(generation) && sentenceRecorder?.isRecording == true) {
            return sentenceRecorder.acquireScan(SystemClock.elapsedRealtime()).also {
                currentScanAudioContextId = it
            }
        }
        return null
    }

    private fun ocrOptions() = OcrOptions(effectiveOcrEngines, deferWholeImage = settings.ocrSaving)

    private fun smallText() = ocrBoostMode(settings.smallText, effectiveOcrEngines, settings.textSource)

    /** The aim's row in [captured], so the on-device draft reads the text there first. */
    private fun scanFocus(captured: CapturedScreen): Float? {
        if (state == State.DOCKED) return null
        val (_, y) = aim ?: aimPoint()
        return y - captured.top
    }

    private fun logUpdate(update: OcrUpdate, millis: Long) {
        val kind = if (update is OcrUpdate.Final) "final" else "draft"
        val error = (update as? OcrUpdate.Final)?.lensError?.let { ", Lens: ${it::class.simpleName}" }.orEmpty()
        Log.i(TAG, "OCR $kind from ${update.page.engine}: ${update.page.paragraphs.size} paragraphs in $millis ms$error")
    }

    /** On-demand small text: the aim rests where nothing was recognized, so its band goes to Lens once. */
    private fun scheduleBandAt(y: Float) {
        if (scanSource !is LookupSource.Screen || smallText() != SmallTextMode.ON_DEMAND || !ocrFinal) return
        val shot = screenshot ?: return
        bandTimer?.cancel()
        // Cancelled with the scan (resetScan), so the screenshot is still the scan's.
        bandTimer = scope.launch {
            delay(BAND_DELAY_MS)
            val bands = ScreenBands.of(shot.bitmap.width, shot.bitmap.height)
            refineBand(shot, ScreenBands.nearest(bands, y - shot.screen.top))
        }
    }

    /** Recognizes one band of [shot] again and adds the lines found where the page had no text. */
    private fun refineBand(shot: SharedScreenshot, index: Int) {
        if (layout == null) return
        val source = scanSource as? LookupSource.Screen ?: return
        if (!screenReads.isOpen(source.generation) || !requestedBands.add(index) || !shot.retain()) return
        val screen = shot.screen
        val band = ScreenBands.of(screen.bitmap.width, screen.bitmap.height)[index]
        // Started at once, so the band gives the screenshot back even when it is cancelled before it runs.
        bandJobs += scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val found = try {
                // The crop is made and freed inside the block, which withContext waits for even when cancelled.
                withContext(Dispatchers.Default) {
                    val crop = Bitmap.createBitmap(
                        screen.bitmap,
                        band.left.toInt(),
                        band.top.toInt(),
                        band.width.toInt(),
                        band.height.toInt(),
                    )
                    try {
                        ocr.recognizeRegion(crop, language)
                    } finally {
                        // createBitmap returns the screenshot itself when the band is the whole of it.
                        if (crop !== screen.bitmap) crop.recycle()
                    }
                }
            } finally {
                shot.release()
            }
            val current = layout ?: return@launch
            if (sentenceEditor.isShowing) return@launch
            val added = found?.offset(screen.left.toFloat(), screen.top + band.top) ?: return@launch
            val merged = current.page.withMissingFrom(added)
            Log.d(TAG, "Band $index added ${merged.paragraphs.size - current.page.paragraphs.size} paragraphs")
            if (merged === current.page) return@launch
            layout = TextLayout(merged)
            currentLayoutId = ++layoutSequence
            hit = null
            if (state != State.DOCKED && !popupDismissed) aim?.let { (x, y) -> onAim(x, y) }
        }
    }

    /** The reads of the screen; scans reach them only through [screenReads]. */
    private inner class ControllerScreenReader : ScreenReader<CapturedScreen> {
        override fun prepareCloud() {
            scope.launch(Dispatchers.Default) { ocr.prepareLens() }
        }

        override suspend fun capture(): CapturedScreen {
            val (cx, cy) = bubbleCenter()
            return capturer.capture(cx.roundToInt(), cy.roundToInt(), settings.multiWindowCapture) { displayCapture ->
                setOverlaysAlpha(0f)
                try {
                    delay(HIDE_FRAME_MS)
                    displayCapture()
                } finally {
                    setOverlaysAlpha(1f)
                }
            }
        }

        override fun discard(shot: CapturedScreen) = shot.bitmap.recycle()

        override suspend fun readAppText(): OcrPage? {
            val screen = screenBounds()
            val separator = language.support.wordSeparator
            return accessibilityReads.read { active ->
                accessibilityText.read(screen.width.toInt(), screen.height.toInt(), separator, isActive = active)
            }
        }
    }

    // region Photo source

    private fun reconcileLookupSource() = onLookupSource(lookupSources.source.value)

    /**
     * The source changed while the bubble is out: the photo under it moved, the bubble docks because the photo is no
     * longer shown, or the old scan closes and a photo's text takes its place. Docked, only the glyph follows.
     */
    private fun onLookupSource(source: LookupSource) {
        showGlyph()
        // Returning from a translucent helper Activity (sentence editor, image picker, etc.) to the exact same photo
        // recognition bumps LookupSource.generation; adopt the live generation immediately even while returning or
        // retaining note context so duplicate checks and Anki Add never see a stale photo generation.
        val open = scanSource
        if (!sentenceEditor.isShowing &&
            open is LookupSource.Photo &&
            source is LookupSource.Photo &&
            open.documentId == source.documentId &&
            open.revision == source.revision &&
            open.generation != source.generation
        ) {
            if (sentenceEditorReturning) {
                sentenceEditorReturnJob?.cancel()
                sentenceEditorReturnJob = null
                sentenceEditorReturning = false
                val reveal = pendingSentenceReturnReveal
                pendingSentenceReturnReveal = null
                reveal?.invoke()
            }
            if (externalImageUiActive || popupNotes.retainsContext) {
                scanSource = open.copy(generation = source.generation)
            } else if (open.viewport != source.viewport) {
                onPhotoMoved(source)
            } else {
                scanSource = source
            }
            return
        }
        if (externalImageUiActive || popupNotes.retainsContext || sentenceEditor.isShowing || sentenceEditorReturning) return
        // Null while docked.
        if (open == null) return
        when (sourceChange(open, source)) {
            SourceChange.NONE -> Unit
            SourceChange.MOVED -> onPhotoMoved(source as LookupSource.Photo)
            SourceChange.DOCK -> if (touching) {
                // Docked under the finger, the rest of the touch would drag a docked bubble and leave it out of the
                // dock with no source. The scan closes now, the bubble docks when the touch ends.
                Log.d(TAG, "Photo left: bubble docks when released")
                closeScan()
                scanSource = source
                updateAimVisuals()
                dockOnRelease = true
            } else {
                Log.d(TAG, "Photo left: bubble docked")
                dock()
            }
            SourceChange.CLOSE, SourceChange.WAIT -> {
                if (source is LookupSource.NoText && source.recognizing) dockOnRelease = false
                closeScan()
                scanSource = source
                bubbleView.loading = source is LookupSource.NoText && source.recognizing
                updateAimVisuals()
            }
            SourceChange.ATTACH -> {
                // Held over a photo again: it no longer docks when released.
                dockOnRelease = false
                closeScan()
                scanSource = source
                updateAimVisuals()
                attachPhoto(source as LookupSource.Photo, flashLines = false)
            }
        }
    }

    /** Aims at the photo's stored text: no screenshot, app text or recognition, and in the photo's language. */
    private fun attachPhoto(source: LookupSource.Photo, flashLines: Boolean) {
        Log.d(TAG, "Photo text attached (${if (flashLines) "tap" else "pull-out"}, ${source.recognition.page.paragraphs.size} paragraphs)")
        releaseCurrentScanAudioContext()
        scanLanguage.value = source.recognition.language
        loadDictionaryStyles()
        scanJob = scope.launch {
            try {
                val key = source.documentId to source.revision
                val photoText = photoLayout?.takeIf { it.first == key }?.second
                    ?: withContext(Dispatchers.Default) { TextLayout(source.recognition.page).also(TextLayout::prepare) }.also { photoLayout = key to it }
                val ready = installation.current(language)
                // The stored text needs no recognition model, only the dictionaries.
                if (!ready.dictionaryReady) {
                    ocrFinal = true
                    showMessage(ready.message(service), installation = true)
                    return@launch
                }
                popup.page.prepare()
                onLayout(photoText, final = true, lensError = null, flashLines = flashLines)
            } finally {
                ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
            }
        }
}

    /**
     * The photo moved under the bubble: the highlights and the popup follow it, and the aim, which stayed where it was
     * on the screen, now points at another part of the photo, as if the bubble had moved. A popup the user closed stays
     * closed until the bubble itself moves.
     */
    private fun onPhotoMoved(source: LookupSource.Photo) {
        textSelection.dismiss()
        dismissSentenceEditorForced(restoreBubble = true)
        scanSource = source
        val layout = layout ?: return
        if (layerView.linesShown) layerView.moveLines(layout.lineBoxes().mapNotNull(frame::toScreen))
        val view = shownLookup
        val start = view?.start
        if (view != null && start != null && view.layout === layout) {
            val boxes = layout.boxesFor(start, view.matched.coerceAtLeast(1)).mapNotNull(frame::toScreen)
            layerView.setWordBoxes(if (settings.highlightWord) boxes else emptyList())
            val anchor = Box.unionOf(boxes)
            shownLookup = view.copy(anchor = anchor ?: view.anchor)
            // A word moved out of the photo's visible part keeps the popup where it was.
            if (anchor != null) {
                val usable = cachedPhotoUsableBounds ?: usableBounds().also { cachedPhotoUsableBounds = it }
                popup.move(anchor, bubbleBox(), usable, MAX_POPUP_DP * density)
            }
        }
        if (popupDismissed) return
        val (x, y) = aim ?: aimPoint()
        onAim(x, y, moving = true)
    }

    // endregion

    /** The popup too: a note's screenshot in app-text-only mode is taken while it is shown. */
    private fun setOverlaysAlpha(alpha: Float) {
        bubbleView.alpha = if (alpha == 0f) 0f else bubbleView.restingAlpha()
        layerView.alpha = alpha
        popup.alpha = alpha
    }

    /** A new screen text layout: the OCR draft or the final result. */
    private fun onPage(
        page: OcrPage,
        final: Boolean,
        lensError: Throwable?,
        flashLines: Boolean,
    ) = onLayout(TextLayout(page), final, lensError, flashLines)

    /** A new text layout, which lies on the screen as [frame] places it. */
    private fun onLayout(
        newLayout: TextLayout,
        final: Boolean,
        lensError: Throwable?,
        flashLines: Boolean,
    ) {
        layout = newLayout
        currentLayoutId = ++layoutSequence
        ocrEngine = newLayout.page.engine
        ocrFinal = final
        ocrOffline = lensError is OfflineException
        if (final) this.lensError = lensError
        if (ocrFinal) bubbleView.loading = false
        if (flashLines && !textSelection.isShowing) {
            layerView.flashLines(newLayout.lineBoxes().mapNotNull(frame::toScreen), FLASH_HOLD_MS)
        }
        hit = null
        if (state == State.DOCKED || popupDismissed) return
        if (popup.isAudioEditorActive) {
            lookupDeferredByEditor = true
            return
        }
        val (x, y) = aim ?: aimPoint()
        onAim(x, y)
        // The final text has no word under the aim: the word shown from the draft stays, without the spinner and with ➕.
        // Its note takes the word and the sentence from the draft, as the note always holds the word the popup shows.
        if (hit == null && ocrFinal) refreshPopup()
        if (hit == null && ocrFinal && newLayout.page.paragraphs.isEmpty()) {
            val photo = scanSource is LookupSource.Photo
            showMessage(service.getString(if (photo) R.string.overlay_no_text_photo else R.string.overlay_no_text))
        }
    }

    /** @param moving the bubble moved the aim here, rather than a new scan result arriving under it. */
    private fun onAim(x: Float, y: Float, moving: Boolean = false) {
        if (textSelection.isShowing || sentenceEditor.isShowing) return
        aim = x to y
        if (popup.isAudioEditorActive) {
            lookupDeferredByEditor = true
            return
        }
        if (moving) popupDismissed = false
        val layout = layout ?: return
        val position = layout.hitTest(frame, x, y, HIT_TOLERANCE_DP * density)
        if (position == null) {
            if (moving) hideWhenOffWord(layout, x, y)
            scheduleBandAt(y)
            return
        }
        bandTimer?.cancel()
        if (position == hit) return
        hit = position
        showLookup(layout, position)
    }

    /**
     * "When the aim leaves the word": the aim moved onto no text, away from the word shown or being looked up, so the
     * popup closes. A message (no text, an error) belongs to no word and stays.
     */
    private fun hideWhenOffWord(layout: TextLayout, x: Float, y: Float) {
        if (!settings.hideOffWord) return
        val word = shownLookup?.takeIf { popup.isShowing }?.anchor
            ?: hit?.let { Box.unionOf(layout.boxesFor(it, 1).mapNotNull(frame::toScreen)) }
            ?: return
        if (word.distanceTo(x, y) <= OFF_WORD_DP * density) return
        Log.d(TAG, "Popup closed: the aim left the word")
        closePopup()
    }

    private var noteSourceSequence = 0L

    private fun showLookup(layout: TextLayout, aimed: TextPosition) {
        val word = wordStart(layout, aimed, language.support)
        val earliest = earliestStart(layout, word, language.support)
        val earlier = word.offset - earliest.offset
        val query = layout.textFrom(earliest, scanLength + earlier)
        val aimedAt = layout.textFrom(earliest, earlier).length
        val aimedCharAt = layout.textFrom(earliest, aimed.offset - earliest.offset).length
        val fromOcr = (engineAt(layout, aimed) ?: layout.page.engine) != OcrEngineType.ACCESSIBILITY
        val viewLayoutId = currentLayoutId
        val previous = lookupJob
        lookupJob = scope.launch {
            previous?.cancelAndJoin()
            // Within the word shown the results stay, unless they came from inside it for another character or
            // another part of a hyphenated word is aimed at.
            val cached = shownLookup?.takeIf { view ->
                view.query == query && view.fromOcr == fromOcr && popup.isShowing && (
                    view.aimedCharAt == aimedCharAt ||
                        view.results.firstOrNull()?.covers(aimedCharAt) != false &&
                        language.support.partStarts(query, aimedAt, view.aimedCharAt) ==
                        language.support.partStarts(query, aimedAt, aimedCharAt)
                    )
            }
            val results = cached?.results
                ?: lookupResults(query, aimedAt = aimedAt, aimedCharAt = aimedCharAt, fromOcr = fromOcr)
            // The first result may be a word that starts before the aimed one.
            val shownAt = results.firstOrNull()?.start ?: aimedAt
            val position = earliest.copy(offset = earliest.offset + query.codePointCount(0, shownAt))
            val text = query.substring(shownAt)
            val kanji = if (cached != null) cached.kanji else if (results.isEmpty()) characterEntry(text) else null
            // Nothing found: no popup, as with Yomitan's auto-hide. Only a missing dictionary is worth a message.
            if (results.isEmpty() && kanji == null && lookup.hasTermDictionaries(language)) {
                if (!popup.hideLookup()) return@launch
                cancelAiPanelJob()
                cancelTranslateJob()
                layerView.setWordBoxes(emptyList())
                setShownLookup(null)
                hapticWord = null
                popupNotes.onResultsHidden()
                popupNotes.translationSession.clear()
                return@launch
            }
            val matched = PageState.matchedLength(results, kanji)
            // On the screen, cut to the part of a photo that shows.
            val boxes = layout.boxesFor(position, matched.coerceAtLeast(1)).mapNotNull(frame::toScreen)
            layerView.setWordBoxes(if (settings.highlightWord) boxes else emptyList())
            val anchor = Box.unionOf(boxes) ?: return@launch
            val message = if (results.isEmpty() && kanji == null) noResultsMessage() else null
            val view = LookupView(
                text,
                matched,
                results,
                message,
                start = position,
                layout = layout,
                layoutId = viewLayoutId,
                kanji = kanji,
                anchor = anchor,
                query = query,
                aimedCharAt = aimedCharAt,
                fromOcr = fromOcr,
                noteSourceId = (++noteSourceSequence).toString(),
            )
            val word = results.firstOrNull()?.term?.let { it.expression to it.reading } ?: kanji?.let { it.character to "" }
            if (word != null && word != hapticWord) haptic()
            hapticWord = word
            popupNotes.refreshActions()
            val state = popupStateOffMain(view)
            if (popup.isAudioEditorActive || sentenceEditor.isShowing) return@launch
            val sameShownTerms = popup.willRefine(anchor) && shownLookup?.let { prev ->
                prev.message == view.message &&
                    prev.kanji?.character == view.kanji?.character &&
                    prev.results.map { it.term.expression to it.term.reading } ==
                    view.results.map { it.term.expression to it.term.reading }
            } == true
            if (!sameShownTerms) pushedViewDepth = 0
            setShownLookup(view)
            if (popup.show(state, anchor, bubbleBox(), usableBounds(), MAX_POPUP_DP * density)) {
                popupNotes.onResultsShown(results, position)
            } else {
                notifyWebViewUnavailableIfNeeded()
            }
        }
    }

    /**
     * @param link [text] is a dictionary link's term, looked up whole rather than as text at the aim point.
     * @param aimedAt where the aimed word starts in [text], after the words before it that the language looks up from.
     * @param aimedCharAt where the aimed character is in [text].
     * @param fromOcr [text] was recognized in a screenshot; a link's term never is.
     */
    private suspend fun lookupResults(
        text: String,
        link: Boolean = false,
        primaryReading: String? = null,
        aimedAt: Int = 0,
        aimedCharAt: Int = aimedAt,
        fromOcr: Boolean = false,
    ): List<LookupResult> = try {
        ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.LOOKUP)
        val started = System.currentTimeMillis()
        val results = if (link) {
            lookup.lookupQuery(text, language, primaryReading)
        } else {
            lookup.lookup(
                text,
                language,
                primaryReading = primaryReading,
                aimedAt = aimedAt,
                aimedCharAt = aimedCharAt,
                fromOcr = fromOcr,
            )
        }
        results.also {
            Log.d(TAG, "Lookup found ${it.size} entries in ${System.currentTimeMillis() - started} ms")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Lookup failed", e.redacted())
        emptyList()
    } finally {
        ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
    }

    /** The kanji entry shown when no word starts at [text]; null when there is none or the lookup failed. */
    private suspend fun characterEntry(text: String): KanjiResult? = try {
        lookup.characterEntry(text, language)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Kanji lookup failed", e.redacted())
        null
    }

    private suspend fun noResultsMessage(): String = service.getString(noResultsText(lookup.noTermDictionary(language)))

    /** Looks up a link target or tap query from inside the popup and shows it on top of the current view. */
    private fun lookupPopupQuery(query: String, primaryReading: String?, fromTap: Boolean = false) {
        val shown = shownLookup
        scope.launch {
            val results = lookupResults(query, link = true, primaryReading = primaryReading)
            val kanji = if (results.isEmpty()) characterEntry(query) else null
            if (fromTap && results.isEmpty() && kanji == null) return@launch
            val matched = PageState.matchedLength(results, kanji)
            val message = if (results.isEmpty() && kanji == null) noResultsMessage() else null
            val state = popupStateOffMain(LookupView(query, matched, results, message, kanji = kanji, noteSourceId = shown?.noteSourceId))
            // A lookup of another word replaced the popup meanwhile; the link belonged to the old one.
            if (shownLookup !== shown || !popup.isShowing || popup.isAudioEditorActive || sentenceEditor.isShowing) {
                return@launch
            }
            pushedViewDepth++
            popup.push(state)
            popupNotes.onResultsShown(results)
        }
    }

    /** A scan that ended without text: nothing more will come, so the popup shows no spinner. */
    private fun showScanError(message: Int) = showScanError(service.getString(message))

    private fun showScanError(message: String) {
        ocrFinal = true
        bubbleView.loading = false
        if (popupDismissed) return
        showMessage(message)
    }

    private fun showMessage(message: String, installation: Boolean = false, ocrModels: Boolean = false) {
        if (popup.isAudioEditorActive || textSelection.isShowing || sentenceEditor.isShowing) return
        // A lookup still running would draw its word over the message.
        lookupJob?.cancel()
        lookupJob = null
        cancelAiPanelJob()
        cancelTranslateJob()
        pushedViewDepth = 0
        val (x, y) = aim ?: aimPoint()
        val anchor = Box.fromCenter(x, y, 1f, 1f)
        val view = LookupView("", 0, emptyList(), message)
        setShownLookup(null)
        popupNotes.onResultsHidden()
        popupNotes.translationSession.clear()
        val page = if (installation || ocrModels) {
            PageState.build(service, pageTheme(), "", 0, emptyList(), message, installation = installation, ocrModels = ocrModels, language = language)
        } else {
            popupState(view)
        }
        if (!popup.show(page, anchor, bubbleBox(), usableBounds(), MAX_POPUP_DP * density)) {
            notifyWebViewUnavailableIfNeeded()
        }
    }

    private fun notifyWebViewUnavailableIfNeeded() {
        if (popup.page.webViewAvailable) return
        val now = SystemClock.elapsedRealtime()
        if (lastWebViewUnavailableToastAt?.let { now - it < WEBVIEW_UNAVAILABLE_TOAST_COOLDOWN_MS } == true) return
        lastWebViewUnavailableToastAt = now
        Toast.makeText(service, R.string.webview_unavailable_message, Toast.LENGTH_LONG).show()
    }

    /** Pushes OCR status, sentence override, and theme changes into the popup without a new lookup. */
    private fun refreshPopup(onUpdated: (() -> Unit)? = null, onComplete: (() -> Unit)? = null) {
        val view = shownLookup ?: run {
            onUpdated?.invoke()
            onComplete?.invoke()
            return
        }
        if (!popup.isShowing || popup.isAudioEditorActive) {
            onUpdated?.invoke()
            onComplete?.invoke()
            return
        }
        val expectedRevision = sentenceOverrides.revision
        popupRefreshJob?.cancel()
        popupRefreshJob = scope.launch {
            try {
                val state = popupStateOffMain(view)
                if (shownLookup?.noteSourceId == view.noteSourceId &&
                    shownLookup != null &&
                    sentenceOverrides.revision == expectedRevision
                ) {
                    popup.update(state)
                }
                onUpdated?.invoke()
            } finally {
                onComplete?.invoke()
            }
        }
    }

    /**
     * What a note takes from the scan, fixed when its ➕ is pressed: the sentence around the word shown then, and the
     * source image on request. ➕ waits for the scan's final text ([noteWaitsForText]).
     */
    private fun noteSource(): NoteSource {
        val (layout, position) = shownPosition()
        val sentence = shownSentence()
        val scan = scanId
        val audioContextId = currentScanAudioContextId
        val photo = scanSource as? LookupSource.Photo
        val capturedPackage = foregroundPackage
        // The word's paragraph with the padding around it, in the coordinates of the note's image.
        fun focusIn(image: Box, padding: Float): Box? {
            if (layout == null || position == null) return null
            return CropFocus.of(layout.readingParagraphs[position.paragraphIndex].lines.map { it.box }, padding, image)
        }
        suspend fun resolveDocumentTitle(includeDocumentTitle: Boolean): String {
            if (!includeDocumentTitle) return ""
            // A photo's text comes from the camera, not from the app in front.
            if (photo != null) return service.getString(R.string.anki_photo_document_title)
            val pkg = capturedPackage ?: return ""
            return appLabelOffMain(pkg).orEmpty()
        }
        fun isPhotoValid(withScreenshot: Boolean): Boolean {
            if (photo == null) return true
            if (scan != scanId) return false
            val live = lookupSources.source.value
            if (live is LookupSource.Photo &&
                live.documentId == photo.documentId &&
                live.revision == photo.revision
            ) {
                return true
            }
            // While returning from SentenceEditorActivity over Camera Photo Lookup, CameraScreen's ON_RESUME
            // may still be in flight for a few milliseconds; allow non-screenshot in-memory sentence reads.
            return !withScreenshot && sentenceEditorReturning
        }
        suspend fun buildContext(withScreenshot: Boolean, includeDocumentTitle: Boolean): NoteContext {
            val documentTitle = resolveDocumentTitle(includeDocumentTitle)
            return if (photo != null) {
                if (!isPhotoValid(withScreenshot)) throw CancellationException("Photo source changed")
                val pinned = if (withScreenshot) photos.pinImage(photo.documentId) else null
                // A photo deleted or replaced meanwhile drops the note, as any change of the source does.
                if (!isPhotoValid(withScreenshot)) {
                    pinned?.close()
                    throw CancellationException("Photo source changed")
                }
                if (withScreenshot && pinned == null) throw IOException(service.getString(R.string.anki_photo_unavailable))
                val image = pinned?.let(::PhotoNoteImage)
                // The editor shows the whole photo, as the viewer does before zooming: the padding is the same there
                // whatever the viewer's zoom.
                val padding = FOCUS_PADDING_DP * density / photo.viewport.fitScale
                NoteContext(sentence, image, image?.let { focusIn(it.bounds, padding) }, documentTitle)
            } else {
                val image = if (withScreenshot) notePicture(scan)?.let(::ScreenNoteImage) else null
                NoteContext(
                    sentence = sentence,
                    image = image,
                    focus = image?.let { focusIn(it.bounds, FOCUS_PADDING_DP * density) },
                    documentTitle = documentTitle,
                    audioContextId = audioContextId,
                )
            }
        }
        return object : NoteSource {
            override suspend fun context(screenshot: Boolean) = buildContext(screenshot, includeDocumentTitle = true)
            override suspend fun context(screenshot: Boolean, includeDocumentTitle: Boolean) =
                buildContext(screenshot, includeDocumentTitle)
            override suspend fun sentence(): Sentence? {
                if (!isPhotoValid(withScreenshot = false)) throw CancellationException("Photo source changed")
                return sentence
            }
            override fun retainAudio(): SentenceRecorder.ContextLease? =
                if (photo == null) audioContextId?.let { sentenceRecorder?.retainContext(it) } else null
        }
    }

    /**
     * Where the shown word is: its layout and position. The word's position belongs to the layout it was found in,
     * which a later OCR result may have replaced.
     */
    private fun shownPosition(): Pair<TextLayout?, TextPosition?> {
        val shown = shownLookup?.takeIf { it.layout != null }
        return if (shown != null) shown.layout to shown.start else layout to hit
    }

    /** The sentence around the shown word, which `{sentence}` and the translation button take. */
    private fun shownSentence(): Sentence? {
        shownLookup?.let { sentenceOf(it) }?.let { return it }
        val (layout, position) = shownPosition()
        if (layout == null || position == null) return null
        return sentenceAt(layout, position, 1)
    }

    private fun setShownLookup(view: LookupView?) {
        popupRefreshJob?.cancel()
        popupRefreshJob = null
        shownLookup = view
        hasSentenceContextFlow.value = computeHasSentenceContext(view)
    }

    private fun computeHasSentenceContext(view: LookupView?, precomputedSentence: Sentence? = null): Boolean {
        if (view == null) return false
        val sentence = precomputedSentence ?: sentenceOf(view)
        val matchedWord = sentence?.body?.ifBlank { null } ?: matchedPrefix(view.text, view.matched)
        val headword = view.results.firstOrNull()?.term?.expression ?: view.kanji?.character
        return AiContextHelper.hasSentenceContext(sentence?.text, matchedWord, headword)
    }

    private fun dismissSentenceEditorForced(restoreBubble: Boolean, startReturnWindow: Boolean = true) {
        val wasOpen = sentenceEditor.isShowing
        if (!wasOpen) return
        sentenceEditor.dismiss(notifyDismiss = false)
        if (startReturnWindow) beginSentenceEditorReturnWindow()
        popup.isSentenceEditorActive = false
        layerView.concealed = false
        if (!externalImageUiActive) popup.setConcealedForDeferred(false)
        if (restoreBubble) restoreBubbleAfterForcedEditorDismiss()
    }

    private fun restoreBubbleAfterForcedEditorDismiss() {
        if (attached && !deferredCaptureActive && !popup.isAudioEditorActive && !textSelection.isShowing) {
            setBubbleVisible(true)
            updateAimVisuals()
        }
    }

    private fun beginSentenceEditorReturnWindow(
        delayMs: Long = SENTENCE_EDITOR_RETURN_FOCUS_MS,
        afterReconcile: (() -> Unit)? = null,
    ) {
        sentenceEditorReturnJob?.cancel()
        sentenceEditorReturning = true
        pendingSentenceReturnReveal = afterReconcile
        sentenceEditorReturnJob = scope.launch {
            delay(delayMs)
            val foreground = currentForegroundPackage()
            sentenceEditorReturning = false
            val reveal = pendingSentenceReturnReveal
            pendingSentenceReturnReveal = null
            foreground?.let(::onForegroundApp)
            reconcileLookupSource()
            reveal?.invoke()
        }
    }

    private fun matchedPrefix(text: String, matchedCodePoints: Int): String {
        if (text.isEmpty() || matchedCodePoints <= 0) return text
        val end = try {
            text.offsetByCodePoints(0, matchedCodePoints.coerceAtMost(text.codePointCount(0, text.length)))
        } catch (_: IndexOutOfBoundsException) {
            text.length
        }
        return text.substring(0, end)
    }

    private fun cancelAiPanelJob() {
        aiPanelRunner.cancelAll()
    }

    private fun cancelTranslateJob() {
        translateJob?.cancel()
        translateJob = null
    }

    /** The sentence around [view]'s word with any committed override; null for a view of no word on screen. */
    private fun effectiveSentence(view: LookupView): EffectiveSentence? {
        val layout = view.layout ?: return null
        val position = view.start ?: return null
        return SentenceContextBuilder.resolveEffective(
            scanId = scanId,
            layoutId = view.layoutId,
            layout = layout,
            position = position,
            matchedCodePoints = view.matched.coerceAtLeast(1),
            language = language,
            variantMatched = view.results.firstOrNull()?.variantMatched,
            overrides = sentenceOverrides,
        )
    }

    /** The sentence around [view]'s word; null for a view of no word on screen (a message, a dictionary link). */
    private fun sentenceOf(view: LookupView): Sentence? = effectiveSentence(view)?.sentence

    private fun sentenceAt(layout: TextLayout, position: TextPosition, matched: Int, variantMatched: String? = null): Sentence {
        val (paragraph, index) = layout.paragraphText(position)
        val length = layout.textFrom(position, matched).length
        return Sentence.extract(paragraph, index, length, language, variantMatched)
    }

    /**
     * The scan's screenshot, retained for a note that releases it; in app-text-only mode it is taken now. Null once the
     * scan [scan] was closed, as the crop editor must not open after it, and for a photo's text: the screen shows the
     * photo viewer, not the text's source.
     */
    private suspend fun notePicture(scan: Int): SharedScreenshot? {
        if (scan != scanId) return null
        val source = scanSource as? LookupSource.Screen ?: return null
        // Without recognition no screenshot is taken during the scan.
        if (screenshot == null && screenshotSkipped) {
            val captured = try {
                screenReads.capture(source.generation)
            } catch (e: CaptureException) {
                Log.w(TAG, "No screenshot for the note", e)
                null
            } catch (_: SourceChangedException) {
                null
            }
            // The scan may have closed meanwhile, or another note taken a screenshot.
            if (captured != null) {
                if (scan == scanId && screenshot == null) screenshot = SharedScreenshot(captured) else captured.bitmap.recycle()
            }
        }
        return screenshot?.takeIf { scan == scanId && it.retain() }
    }

    private suspend fun appLabelOffMain(packageName: String): String? {
        appLabelCache[packageName]?.let { return it }
        return withContext(Dispatchers.IO) {
            appLabel(packageName)?.also { appLabelCache[packageName] = it }
        }
    }

    private fun appLabel(packageName: String): String? = runCatching {
        val packageManager = service.packageManager
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull()

    private fun loadDictionaryStyles() {
        val currentLanguage = language
        pageStylesJob?.cancel()
        pageStylesJob = scope.launch {
            val styles = try {
                lookup.styles(currentLanguage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Loading dictionary styles failed", e)
                return@launch
            }
            if (styles !== pageStyles) {
                val encoded = withContext(Dispatchers.Default) {
                    json.encodeToJsonElement(ListSerializer(DictionaryStyle.serializer()), styles)
                }
                if (language != currentLanguage) return@launch
                pageStyles = styles
                popup.page.setStyles(encoded)
            }
            val tagNotes = runCatching { lookup.tagNotes(service.resources) }
                .onFailure { if (it is CancellationException) throw it else Log.w(TAG, "Loading tag descriptions failed", it) }
                .getOrDefault(emptyList())
            if (tagNotes !== pageTagNotes) {
                val encoded = withContext(Dispatchers.Default) {
                    json.encodeToJsonElement(ListSerializer(DictionaryTagNotes.serializer()), tagNotes)
                }
                if (language != currentLanguage) return@launch
                pageTagNotes = tagNotes
                popup.page.setTagNotes(encoded)
            }
        }
    }

    /** [popupState] for large result sets: the OCR status is read here, the JSON is written on a worker thread. */
    private suspend fun popupStateOffMain(view: LookupView): String {
        val theme = pageTheme()
        val pending = scanJob?.isActive == true && !ocrFinal
        val engineStatus = engineStatus()
        val engine = engineLabelText(engineStatus)
        val engineKind = engineStatus.kind
        val hideSource = !settings.showSourceText
        val ocrError = ocrErrorText()
        val noteWait = noteWaitsForText(pending, aimedEngine())
        val effective = effectiveSentence(view)
        val sentence = effective?.sentence?.text.orEmpty()
        val sentenceEditable = effective != null && !hideSource && view.message == null
        val sentenceModified = effective?.isModified == true
        val sentenceRevision = sentenceOverrides.revision
        val currentLanguage = language
        return withContext(Dispatchers.Default) {
            PageState.build(
                service, theme, view.text, view.matched, view.results, view.message, pending, engine, engineKind, hideSource, ocrError,
                noteWait, view.kanji, sentence, sentenceEditable, sentenceModified, sentenceRevision,
                language = currentLanguage, wordPosition = view.start,
                noteSourceId = view.noteSourceId,
            )
        }
    }

    /** A photo's label follows the engines its text was recognized with, not the screen's setting. */
    private fun engineStatus(): EngineLabel {
        val engine = aimedEngine()
        val keptBesideCloud = keptWord() != null && ocrEngine == OcrEngineType.LENS
        val engines = (scanSource as? LookupSource.Photo)?.recognition?.settings?.engines ?: effectiveOcrEngines
        return engineLabelOf(engine, ocrFinal, engines, ocrOffline, keptBesideCloud)
    }

    private fun engineLabelText(label: EngineLabel): String = when (label) {
        EngineLabel.NONE -> ""
        EngineLabel.LENS -> service.getString(R.string.overlay_engine_lens)
        EngineLabel.APP_TEXT -> service.getString(R.string.overlay_engine_app_text)
        EngineLabel.DRAFT -> service.getString(R.string.overlay_engine_draft)
        EngineLabel.DEVICE -> service.getString(R.string.overlay_engine_device_only)
        EngineLabel.DEVICE_OFFLINE -> service.getString(R.string.overlay_engine_offline)
        EngineLabel.DEVICE_LENS_UNAVAILABLE -> service.getString(R.string.overlay_engine_device)
    }

    /**
     * Where the word under the aim came from: text added around app text keeps its own engine. A word kept from an
     * earlier layout ([keptWord]) keeps the engine that read it.
     */
    private fun aimedEngine(): OcrEngineType? {
        val kept = keptWord()
        val source = kept?.layout ?: layout
        val position = if (kept != null) kept.start else hit
        val engine = if (source != null && position != null) engineAt(source, position) else null
        return engine ?: kept?.layout?.page?.engine ?: ocrEngine
    }

    /** The engine that read the character at [position] of [layout], else its paragraph's; null when neither says. */
    private fun engineAt(layout: TextLayout, position: TextPosition): OcrEngineType? =
        layout.characterAt(position).engine ?: layout.readingParagraphs.getOrNull(position.paragraphIndex)?.engine

    /** The word shown from an earlier layout, kept because the newer text has no word under the aim. */
    private fun keptWord(): LookupView? = shownLookup?.takeIf { hit == null && it.layout != null && it.layout !== layout }

    private fun popupState(view: LookupView): String {
        val status = engineStatus()
        val engineLabel = engineLabelText(status)
        val pending = scanJob?.isActive == true && !ocrFinal
        val hideSource = !settings.showSourceText
        val effective = effectiveSentence(view)
        return PageState.build(
            context = service,
            theme = pageTheme(),
            text = view.text,
            matched = view.matched,
            results = view.results,
            message = view.message,
            pending = pending,
            engine = engineLabel,
            engineKind = status.kind,
            hideSource = hideSource,
            ocrError = ocrErrorText(),
            noteWait = noteWaitsForText(pending, aimedEngine()),
            kanji = view.kanji,
            sentence = effective?.sentence?.text.orEmpty(),
            sentenceEditable = effective != null && !hideSource && view.message == null,
            sentenceModified = effective?.isModified == true,
            sentenceRevision = sentenceOverrides.revision,
            language = language,
            wordPosition = view.start,
            noteSourceId = view.noteSourceId,
        )
    }

    /** Why cloud recognition failed for this scan, for the ⚠ next to the engine label; empty when it did not. */
    private fun ocrErrorText(): String {
        val error = lensError ?: return ""
        if (effectiveOcrEngines == OcrEngines.DEVICE) return ""
        // A word read from the app's own text does not depend on recognition.
        if (aimedEngine() == OcrEngineType.ACCESSIBILITY) return ""
        return "${cloudErrorReason(error)} ${service.getString(R.string.overlay_ocr_error_fallback)}"
    }

    private fun cloudErrorReason(error: Throwable): String = when (error) {
        is OfflineException -> service.getString(R.string.overlay_ocr_error_offline)
        is LensPausedException -> service.getString(R.string.overlay_ocr_error_paused)
        is SocketTimeoutException -> service.getString(R.string.overlay_ocr_error_timeout)
        is LensHttpException -> when {
            error.code == HTTP_TOO_MANY_REQUESTS -> service.getString(R.string.overlay_ocr_error_too_many)
            error.code == HTTP_FORBIDDEN -> service.getString(R.string.overlay_ocr_error_refused)
            error.code >= HTTP_SERVER_ERROR -> service.getString(R.string.overlay_ocr_error_server, error.code)
            else -> service.getString(R.string.overlay_ocr_error_http, error.code)
        }
        is IOException -> service.getString(R.string.overlay_ocr_error_network)
        else -> service.getString(R.string.overlay_ocr_error_other)
    }

    private fun pageTheme(): PageTheme = when {
        eInk -> PageTheme.E_INK
        isDarkTheme() -> PageTheme.DARK
        else -> PageTheme.LIGHT
    }

    private fun isDarkTheme(): Boolean =
        themeMode.isDark(service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)

    /**
     * A short click from the vibrator. View haptic feedback, and plain vibrations this short, follow the system's
     * touch feedback switch, which many users turn off; the media usage keeps the click that the user enabled here.
     */
    private fun haptic() {
        val vibrator = vibrator?.takeIf { settings.haptics } ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val click = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(click, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
            } else {
                vibrator.vibrate(click)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            vibrator.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(20)
        }
    }

    // endregion

    private inner class PopupCallbacks : LookupPage.Callbacks {
        override fun onClose() = dismissPopup()

        override fun onLookup(query: String, primaryReading: String?, fromTap: Boolean) =
            lookupPopupQuery(query, primaryReading, fromTap = fromTap)

        override fun onOpenUrl(url: String) {
            if (url == OverlayIntents.INSTALLATION_URL) {
                OverlayIntents.openInstallation(service, language)
                dock(resumeVideo = false)
                return
            }
            if (url == OverlayIntents.OCR_MODELS_URL) {
                OverlayIntents.openOcrModels(service, language)
                dock(resumeVideo = false)
                return
            }
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { service.startActivity(intent) }.onFailure { Log.w(TAG, "Cannot open ${redactUrl(url)}", it.redacted()) }
            dock(resumeVideo = false)
        }

        override fun onCopy(text: String, html: String?) = PageState.copy(service, text, html)

        override fun onKanji(character: String) {
            val shown = shownLookup
            scope.launch {
                val result = try {
                    lookup.kanji(character, language)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    KanjiResult(character)
                }
                if (shownLookup !== shown || !popup.isShowing || popup.isAudioEditorActive || sentenceEditor.isShowing) {
                    return@launch
                }
                pushedViewDepth++
                popupNotes.onResultsHidden()
                popup.push(PageState.kanji(service, pageTheme(), result, service.getString(R.string.overlay_no_kanji), language))
            }
        }

        override fun media(dictionary: String, path: String): ByteArray? =
            runBlocking { lookup.media(dictionary, path, language) }

        private fun translateSentence(
            request: Int,
            serviceChoice: TranslationChoice?,
            forceRefresh: Boolean = false,
            allowExternalApp: Boolean = false,
        ) {
            val sentence = shownSentence()?.text
            val expectedRevision = sentenceOverrides.revision
            val expectedSourceId = shownLookup?.noteSourceId
            cancelTranslateJob()
            translateRequestId = request
            translateJob = scope.launch {
                ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.TRANSLATE)
                try {
                    if (allowExternalApp && serviceChoice == null && !sentence.isNullOrBlank()) {
                        val extPkg = translation.settings.current().externalAppPackage
                        if (extPkg != null) {
                            val installed = withContext(Dispatchers.IO) { AiExternalHandoff.isAppInstalled(service, extPkg) }
                            if (!isActive || translateRequestId != request ||
                                sentenceOverrides.revision != expectedRevision ||
                                shownLookup?.noteSourceId != expectedSourceId
                            ) {
                                return@launch
                            }
                            if (installed) {
                                val result = ExternalTranslatorApps.launch(
                                    context = service,
                                    packageName = extPkg,
                                    sentence = sentence,
                                    onDockForExternal = {
                                        popup.page.clearTranslation(request)
                                        dock(resumeVideo = false)
                                    },
                                )
                                if (result == HandoffResult.Launched) return@launch
                            }
                        }
                    }
                    val result = translation.translateForPopup(
                        context = service,
                        sentence = sentence,
                        language = language,
                        explicitChoice = serviceChoice,
                        forceRefresh = forceRefresh,
                    )
                    if (!isActive || translateRequestId != request ||
                        sentenceOverrides.revision != expectedRevision ||
                        shownLookup?.noteSourceId != expectedSourceId
                    ) {
                        return@launch
                    }
                    val text = (result["text"] as? JsonPrimitive)?.contentOrNull
                    if (text != null && sentence != null) {
                        // Store every visible popup translation (standard or AI, auto or manual)
                        // so Anki Add always reuses it with zero extra network calls.
                        popupNotes.translationSession.setTranslation(sentence, text)
                    }
                    popup.page.showTranslation(request, result)
                } finally {
                    ProcessDiagnostics.setLifecycleState(OverlayLifecycleState.IDLE)
                }
            }
        }

        override fun onTranslate(request: Int) {
            val chosen = popupNotes.translationSession.chosenService
            translateSentence(request, chosen, allowExternalApp = chosen == null)
        }

        override fun onCancelTranslation() {
            cancelTranslateJob()
            translateRequestId++
        }

        override fun onTranslationMenu(request: Int) {
            scope.launch {
                val aiAvailable = translation.isAiAvailable()
                val aiDetail = if (aiAvailable) translation.aiMenuDetail() else null
                val externalApps = withContext(Dispatchers.IO) {
                    ExternalTranslatorApps.queryInstalled(service).map { app ->
                        LookupPage.TranslationMenuItem(
                            id = "${ExternalTranslatorApps.MENU_ID_PREFIX}${app.packageName}",
                            label = app.label,
                            iconDataUri = AiExternalHandoff.loadAppIconDataUri(
                                service,
                                app.packageName,
                                verifyInstalled = false,
                            ),
                            external = true,
                        )
                    }
                }
                val items = buildList {
                    add(
                        LookupPage.TranslationMenuItem(
                            "auto",
                            service.getString(R.string.translation_service_auto),
                            service.getString(R.string.translation_service_auto_detail),
                        ),
                    )
                    if (aiAvailable) {
                        add(
                            LookupPage.TranslationMenuItem(
                                "ai",
                                service.getString(R.string.translation_service_ai),
                                aiDetail,
                            ),
                        )
                    }
                    for (svc in TranslationService.entries) {
                        add(LookupPage.TranslationMenuItem(svc.name.lowercase(), svc.label))
                    }
                    addAll(externalApps)
                }
                popup.page.showTranslationMenu(request, items)
            }
        }

        override fun onSelectTranslationService(request: Int, serviceId: String) {
            if (serviceId.startsWith(ExternalTranslatorApps.MENU_ID_PREFIX)) {
                val pkg = serviceId.removePrefix(ExternalTranslatorApps.MENU_ID_PREFIX)
                val sentence = shownSentence()?.text.orEmpty()
                if (sentence.isBlank()) return
                val result = ExternalTranslatorApps.launch(
                    context = service,
                    packageName = pkg,
                    sentence = sentence,
                    onDockForExternal = { dock(resumeVideo = false) },
                )
                if (result == HandoffResult.AppUnavailable) {
                    Toast.makeText(service, R.string.overlay_ai_app_unavailable, Toast.LENGTH_SHORT).show()
                }
                return
            }
            val choice: TranslationChoice? = when {
                serviceId.equals("auto", ignoreCase = true) -> null
                serviceId.equals("ai", ignoreCase = true) -> TranslationChoice.Ai
                else -> TranslationService.entries.firstOrNull {
                    it.name.equals(serviceId, ignoreCase = true)
                }?.let { TranslationChoice.Standard(it) }
            }
            popupNotes.translationSession.chosenService = choice
            // Clear cached translations while keeping chosenService intact (unless returning to auto).
            if (choice == null) {
                popupNotes.translationSession.clear()
            } else {
                popupNotes.translationSession.clearTranslations()
            }
            translateSentence(request, choice)
        }

        override fun onRegenerateTranslation(request: Int) {
            popupNotes.translationSession.clearTranslations()
            translateSentence(request, TranslationChoice.Ai, forceRefresh = true)
        }

        override fun onAiRun(requestId: Int, scenarioId: String, forceRefresh: Boolean) {
            val aiServices = ai ?: return
            val view = shownLookup ?: return
            val effective = effectiveSentence(view)
            val sentenceObj = effective?.sentence
            val matchedWord = sentenceObj?.body?.ifBlank { null } ?: matchedPrefix(view.text, view.matched)
            val firstTerm = view.results.firstOrNull()?.term
            val headword = firstTerm?.expression ?: view.kanji?.character
            val reading = firstTerm?.reading?.ifBlank { null }
            val currentLang = language
            val appLocale = service.resources.configuration.locales[0]
            val expectedRevision = sentenceOverrides.revision
            val expectedSourceId = view.noteSourceId
            aiPanelRunner.run(requestId) { isCurrent ->
                fun stillValid() = isCurrent() &&
                    sentenceOverrides.revision == expectedRevision &&
                    shownLookup?.noteSourceId == expectedSourceId
                val aiSettings = aiServices.settings.current()
                if (!stillValid()) return@run
                val scenario = aiSettings.scenarios.firstOrNull { it.id == scenarioId }
                if (scenario == null) {
                    popup.page.showAiError(requestId, service.getString(R.string.overlay_ai_error_not_configured))
                    return@run
                }
                val context = buildScenarioPromptContext(
                    scenario = scenario,
                    aiSettings = aiSettings,
                    word = matchedWord,
                    headword = headword,
                    reading = reading,
                    sentence = sentenceObj?.text,
                    sourceLanguage = currentLang,
                    appLocale = appLocale,
                    wordStartOffset = effective?.wordStartOffset,
                )
                if (!stillValid()) return@run
                if (aiSettings.isExternalTarget(scenario.target)) {
                    val dispatched = aiServices.dispatcher.dispatch(
                        scenario = scenario,
                        context = context,
                        forceRefresh = false,
                    )
                    if (!stillValid()) return@run
                    if (dispatched is AiDispatchOutcome.Handoff) {
                        val result = AiExternalHandoff.dispatchHandoff(
                            context = service,
                            target = dispatched.target,
                            externalApp = dispatched.externalApp,
                            promptText = dispatched.promptText,
                            onDockForExternal = { dock(resumeVideo = false) },
                        )
                        if (result == HandoffResult.AppUnavailable) {
                            Toast.makeText(service, R.string.overlay_ai_app_unavailable, Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@run
                }
                val dispatched = aiServices.dispatcher.dispatch(
                    scenario = scenario,
                    context = context,
                    forceRefresh = forceRefresh,
                )
                if (!stillValid()) return@run
                when (dispatched) {
                    is AiDispatchOutcome.InPopup -> when (val outcome = dispatched.outcome) {
                        is AiOutcome.Success -> popup.page.showAiResult(
                            requestId = requestId,
                            text = outcome.text,
                            truncated = outcome.truncated,
                            fromCache = outcome.fromCache,
                        )
                        is AiOutcome.Failure -> {
                            if (outcome.error !is AiError.Cancelled) {
                                popup.page.showAiError(requestId, SentenceTranslation.aiErrorText(service, outcome.error))
                            }
                        }
                    }
                    is AiDispatchOutcome.Handoff -> {
                        popup.page.closeAiPanel()
                        val result = AiExternalHandoff.dispatchHandoff(
                            context = service,
                            target = dispatched.target,
                            externalApp = dispatched.externalApp,
                            promptText = dispatched.promptText,
                            onDockForExternal = { dock(resumeVideo = false) },
                        )
                        if (result == HandoffResult.AppUnavailable) {
                            Toast.makeText(service, R.string.overlay_ai_app_unavailable, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        override fun onAiCopyPrompt(scenarioId: String) {
            val aiServices = ai ?: return
            val view = shownLookup ?: return
            val effective = effectiveSentence(view)
            val sentenceObj = effective?.sentence
            val matchedWord = sentenceObj?.body?.ifBlank { null } ?: matchedPrefix(view.text, view.matched)
            val firstTerm = view.results.firstOrNull()?.term
            val headword = firstTerm?.expression ?: view.kanji?.character
            val reading = firstTerm?.reading?.ifBlank { null }
            val currentLang = language
            val appLocale = service.resources.configuration.locales[0]
            scope.launch {
                val aiSettings = aiServices.settings.current()
                val scenario = aiSettings.scenarios.firstOrNull { it.id == scenarioId } ?: return@launch
                val context = buildScenarioPromptContext(
                    scenario = scenario,
                    aiSettings = aiSettings,
                    word = matchedWord,
                    headword = headword,
                    reading = reading,
                    sentence = sentenceObj?.text,
                    sourceLanguage = currentLang,
                    appLocale = appLocale,
                    wordStartOffset = effective?.wordStartOffset,
                )
                val rendered = com.vpr.screenlate.core.ai.AiPromptRenderer.render(scenario, context)
                AiExternalHandoff.copyPrompt(service, rendered.externalText)
            }
        }

        private suspend fun buildScenarioPromptContext(
            scenario: com.vpr.screenlate.core.ai.AiScenario,
            aiSettings: com.vpr.screenlate.core.ai.AiSettings,
            word: String,
            headword: String?,
            reading: String?,
            sentence: String?,
            sourceLanguage: Language,
            appLocale: java.util.Locale,
            wordStartOffset: Int?,
        ): com.vpr.screenlate.core.ai.AiPromptContext {
            val base = AiContextHelper.buildPromptContext(
                word = word,
                headword = headword,
                reading = reading,
                sentence = sentence,
                sourceLanguage = sourceLanguage,
                answerLanguage = aiSettings.answerLanguage,
                appLocale = appLocale,
                wordStartOffset = wordStartOffset,
            )
            if (scenario.builtInKind != com.vpr.screenlate.core.ai.BuiltInScenarioKind.TRANSLATE) return base
            val trSettings = translation.settings.current()
            val transTarget = translation.translator.target(trSettings, sourceLanguage).englishName
            return base.copy(answerLanguageName = transTarget)
        }

        override fun onAiCancel(requestId: Int) {
            aiPanelRunner.cancel(requestId)
        }

        override fun onToggleDictionary(dictionary: String, collapsed: Boolean) {
            scope.launch { pageAppearance.setDictionaryCollapsed(dictionary, collapsed) }
        }

        override fun onViewRestored() {
            if (pushedViewDepth > 0) pushedViewDepth--
        }

        override fun onEditSentence(noteSourceId: String?) {
            val view = shownLookup ?: return
            val viewLayout = view.layout ?: return
            val viewStart = view.start ?: return
            val pending = scanJob?.isActive == true && !ocrFinal
            if (pending || !settings.showSourceText || view.message != null || pushedViewDepth > 0) return
            if (noteSourceId == null || view.noteSourceId != noteSourceId) return
            if (popup.isAudioEditorActive || textSelection.isShowing || sentenceEditor.isShowing ||
                externalImageUiActive || popupNotes.retainsContext
            ) {
                return
            }
            val effective = effectiveSentence(view) ?: return
            val contextParagraphs = SentenceContextBuilder.contextParagraphs(viewLayout, viewStart.paragraphIndex)
            if (contextParagraphs.isEmpty()) return
            val initialSpan = (effective.override as? SentenceOverride.Boundaries)?.span
            val session = SentenceSegments.Session(
                allParagraphs = contextParagraphs,
                targetParagraphIndex = viewStart.paragraphIndex,
                extracted = effective.extracted,
                language = language,
                variantMatched = view.results.firstOrNull()?.variantMatched,
                initialSpan = initialSpan,
            )
            val editorState = SentenceEditorState(session, effective.override)
            val expectedScanId = scanId
            val expectedNoteSourceId = view.noteSourceId
            val expectedKey = effective.key

            bubbleMenu.dismiss()
            sentenceEditorReturnJob?.cancel()
            sentenceEditorReturnJob = null
            sentenceEditorReturning = false
            pendingSentenceReturnReveal = null
            popup.isSentenceEditorActive = true
            layerView.concealed = true
            popup.setConcealedForDeferred(true)
            setBubbleVisible(false)
            updateAimVisuals()
            var committedChange = false
            val shown = sentenceEditor.show(
                state = editorState,
                primaryColor = layerView.primaryColor,
                dark = isDarkTheme(),
                eInk = eInk,
                onCommit = { result ->
                    if (scanId != expectedScanId || shownLookup?.noteSourceId != expectedNoteSourceId || pushedViewDepth > 0) {
                        return@show
                    }
                    val changed = when (result) {
                        SentenceEditorState.CommitResult.Invalid,
                        SentenceEditorState.CommitResult.NoOp,
                        -> false
                        SentenceEditorState.CommitResult.ResetToAuto -> sentenceOverrides.remove(expectedKey)
                        is SentenceEditorState.CommitResult.Apply -> sentenceOverrides.put(expectedKey, result.override)
                    }
                    if (!changed) return@show
                    committedChange = true
                    cancelTranslateJob()
                    translateRequestId++
                    cancelAiPanelJob()
                    val currentView = shownLookup ?: return@show
                    val updatedView = currentView.copy(noteSourceId = (++noteSourceSequence).toString())
                    setShownLookup(updatedView)
                },
                onDismiss = { backgrounded ->
                    popup.isSentenceEditorActive = false
                    val reveal = {
                        if (!sentenceEditor.isShowing) {
                            layerView.concealed = false
                        }
                        if (!externalImageUiActive && !sentenceEditor.isShowing) {
                            popup.setConcealedForDeferred(false)
                        }
                        if (attached && !externalImageUiActive && !popup.isAudioEditorActive &&
                            !textSelection.isShowing && !sentenceEditor.isShowing
                        ) {
                            setBubbleVisible(true)
                            updateAimVisuals()
                        }
                        val touchExploration = service
                            .getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                            ?.isTouchExplorationEnabled == true
                        if (attached && touchExploration && popup.isShowing && !popup.isAudioEditorActive) {
                            popup.page.focusSourceHeader()
                        }
                    }
                    if (backgrounded) {
                        // Leaving via Home/Recents: reconcile foreground app and photo source before un-concealing so
                        // the popup and bubble do not flash over Home or excluded apps.
                        beginSentenceEditorReturnWindow(
                            delayMs = SENTENCE_EDITOR_BACKGROUND_RECONCILE_MS,
                            afterReconcile = reveal,
                        )
                    } else {
                        beginSentenceEditorReturnWindow()
                        if (committedChange) {
                            refreshPopup(
                                onUpdated = { popupNotes.onSentenceChanged() },
                                onComplete = reveal,
                            )
                        } else {
                            reveal()
                        }
                    }
                },
            )
            if (!shown) {
                popup.isSentenceEditorActive = false
                layerView.concealed = false
                if (!externalImageUiActive) popup.setConcealedForDeferred(false)
                if (attached && !deferredCaptureActive && !popup.isAudioEditorActive && !textSelection.isShowing) {
                    setBubbleVisible(true)
                    updateAimVisuals()
                }
            }
        }
    }

    private companion object {
        const val HTTP_FORBIDDEN = 403
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_SERVER_ERROR = 500
        const val TAG = "OverlayController"
        const val AIM_GAP_DP = 20f
        const val DOCK_ZONE_DP = 12f
        /** How far a finger moving the dock must then pull away from the edge to take the bubble out. */
        const val UNDOCK_DISTANCE_DP = 24f

        /** A move from the dock this much more vertical than horizontal (about 60°) moves the dock. */
        const val ALONG_DOCK_RATIO = 1.7f
        const val HIT_TOLERANCE_DP = 12f

        /** How far the aim must leave the word, onto no text, for "When the aim leaves the word": about 3 mm. */
        const val OFF_WORD_DP = 20f

        const val MAX_POPUP_DP = 420f
        const val FLASH_HOLD_MS = 2500L
        const val HIDE_FRAME_MS = 48L
        const val GALLERY_RETURN_FOCUS_MS = 250L
        const val SENTENCE_EDITOR_RETURN_FOCUS_MS = 700L
        const val SENTENCE_EDITOR_BACKGROUND_RECONCILE_MS = 300L
        const val FOCUS_PADDING_DP = 48f
        const val BAND_DELAY_MS = 300L

        /** Long enough for the recognition to copy the screenshot and leave the main thread. */
        const val PAGE_CREATION_DELAY_MS = 150L
        const val WEBVIEW_UNAVAILABLE_TOAST_COOLDOWN_MS = 5_000L
        const val MAX_APP_LABEL_CACHE = 64
    }

    /** The latest recognition result of a scan in screen coordinates; [page] is null when recognition failed. */
    private class Recognized(
        val page: OcrPage?,
        val final: Boolean,
        val lensError: Throwable?,
    )
}

internal fun shouldRefineAllBands(scanFailed: Boolean, hasRecognizedPage: Boolean, mode: SmallTextMode): Boolean =
    !scanFailed && hasRecognizedPage && mode == SmallTextMode.ALWAYS

internal enum class BubbleFlashcardShortcut {
    NONE,
    LAST_ANKI_NOTE,
    OPEN_NAMINORI_APP,
    OPEN_NAMINORI_WEB,
}

internal fun resolveBubbleFlashcardShortcut(
    activeProfile: FlashcardProfile?,
    hasLastAnkiNote: Boolean,
    hasNaminoriToken: Boolean,
    hasNaminoriApp: Boolean,
    offline: Boolean,
): BubbleFlashcardShortcut = when (activeProfile?.kind) {
    FlashcardProfileKind.NAMINORI -> when {
        !activeProfile.configured || !hasNaminoriToken -> BubbleFlashcardShortcut.NONE
        hasNaminoriApp -> BubbleFlashcardShortcut.OPEN_NAMINORI_APP
        !offline -> BubbleFlashcardShortcut.OPEN_NAMINORI_WEB
        else -> BubbleFlashcardShortcut.NONE
    }
    FlashcardProfileKind.ANKI, null -> {
        if (hasLastAnkiNote) BubbleFlashcardShortcut.LAST_ANKI_NOTE else BubbleFlashcardShortcut.NONE
    }
}

/**
 * Serializes AI panel requests so that immediate cancel or rapid scenario switching cancels any in-flight
 * preamble (settings/context lookup) as well as dispatch, preventing stale completions from clobbering newer runs.
 */
internal class AiPanelRunner(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var currentRequestId: Int = 0

    fun run(requestId: Int, block: suspend (isCurrent: () -> Boolean) -> Unit) {
        cancelAll()
        currentRequestId = requestId
        job = scope.launch {
            val isCurrent = { isActive && currentRequestId == requestId }
            block(isCurrent)
        }
    }

    fun cancel(requestId: Int) {
        if (currentRequestId == requestId) {
            cancelAll()
        }
    }

    fun cancelAll() {
        job?.cancel()
        job = null
    }
}
