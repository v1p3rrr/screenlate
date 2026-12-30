package com.vpr.screenlate.overlay

import android.accessibilityservice.AccessibilityService
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.vpr.screenlate.core.ai.AiActionDispatcher
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.AnkiDroid
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.audio.AudioFinder
import com.vpr.screenlate.core.anki.audio.AudioPlayer
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.audio.SentenceAudioStaging
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.common.locale.AppLanguageResources
import com.vpr.screenlate.core.common.diagnostics.BackgroundDiagnostics
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.common.settings.LanguageProfiles
import com.vpr.screenlate.core.media.RecordingSettingsRepository
import com.vpr.screenlate.core.media.SentenceRecorder
import com.vpr.screenlate.core.ocr.CompositeOcr
import com.vpr.screenlate.core.photos.LookupSources
import com.vpr.screenlate.core.photos.PhotoDocuments
import com.vpr.screenlate.dictionary.api.DictionaryLookup
import com.vpr.screenlate.overlay.fonts.PageAppearance
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import com.vpr.screenlate.overlay.translate.SentenceTranslation
import com.vpr.screenlate.overlay.install.LanguageInstallation
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hosts the floating bubble and popup overlays.
 *
 * Accessibility is used because it allows overlay windows without SYSTEM_ALERT_WINDOW and
 * screenshots without a MediaProjection consent prompt.
 */
@AndroidEntryPoint
class ScreenlateAccessibilityService : AccessibilityService() {

    @Inject lateinit var ocr: CompositeOcr

    @Inject lateinit var overlaySettings: OverlaySettingsRepository

    @Inject lateinit var appSettings: AppSettingsRepository

    @Inject lateinit var dictionaryLookup: DictionaryLookup

    @Inject lateinit var ankiDroid: AnkiDroid

    @Inject lateinit var ankiNotes: AnkiNotes

    @Inject lateinit var audioFinder: AudioFinder

    @Inject lateinit var audioSettings: AudioSettingsRepository

    @Inject lateinit var audioPlayer: AudioPlayer

    @Inject lateinit var cropAreaSettings: CropAreaRepository

    @Inject lateinit var sentenceAudioStaging: SentenceAudioStaging

    @Inject lateinit var pageAppearance: PageAppearance

    @Inject lateinit var sentenceTranslation: SentenceTranslation

    @Inject lateinit var aiSettings: AiSettingsRepository
    @Inject lateinit var aiAvailability: AiAvailability
    @Inject lateinit var aiActionDispatcher: AiActionDispatcher

    @Inject lateinit var languageProfiles: LanguageProfiles
    @Inject lateinit var languageInstallation: LanguageInstallation

    @Inject lateinit var lookupSources: LookupSources
    @Inject lateinit var photos: PhotoDocuments
    @Inject lateinit var sentenceRecorder: SentenceRecorder
    @Inject lateinit var recordingSettings: RecordingSettingsRepository

    private val scope = MainScope()
    private var connection = 0
    private var controller: OverlayController? = null
    private var languageResources: AppLanguageResources? = null
    private val systemPackages = DiagnosticPackages(scope, ::classifySystemPackage, clock = SystemClock::elapsedRealtime)
    private val stopDiagnostics by lazy { ServiceStopDiagnostics(packageName, systemPackages::isSystem) }
    private var foregroundCheckJob: Job? = null
    private val pendingAddedWindows = HashMap<Int, Job>()

    // The bubble, popup and crop editor use the app's language, which the system applies to activities only.
    override fun getResources(): Resources {
        val base = baseContext ?: return super.getResources()
        val language = languageResources ?: AppLanguageResources(base).also { languageResources = it }
        return language.resources(super.getResources())
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        BackgroundDiagnostics.update("accessibility_connected") { it.copy(serviceConnected = true) }
        Log.i(TAG, "Service connected")
        connection = OverlayServiceStatus.connected()
        ServiceOffNotification.cancel(this)
        scope.launch {
            overlaySettings.settings.map { it.keepAlive }.distinctUntilChanged().collect {
                BubbleKeepAliveService.keepAlive(this@ScreenlateAccessibilityService, it)
            }
        }
        controller = OverlayController(
            service = this,
            ocr = ocr,
            overlaySettings = overlaySettings,
            appSettings = appSettings,
            lookup = dictionaryLookup,
            pageAppearance = pageAppearance,
            anki = OverlayController.AnkiServices(
                ankiDroid, ankiNotes, audioFinder, audioSettings, audioPlayer, cropAreaSettings, sentenceAudioStaging,
            ),
            translation = sentenceTranslation,
            ai = OverlayController.AiServices(aiSettings, aiAvailability, aiActionDispatcher),
            profiles = languageProfiles,
            installation = languageInstallation,
            lookupSources = lookupSources,
            photos = photos,
            stopDiagnostics = stopDiagnostics,
            sentenceRecorder = sentenceRecorder,
            recordingSettings = recordingSettings,
            foregroundPackageProvider = ::foregroundAppPackage,
            visiblePackagesProvider = ::visibleAppPackages,
            scope = scope,
        ).also { it.start() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.onConfigurationChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            noteWindowsChange(event)
            val changes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.windowChanges else 0
            controller?.onWindowsChanged(isStructuralWindowsChange(Build.VERSION.SDK_INT, changes))
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        stopDiagnostics.windowStateChanged(
            SystemClock.elapsedRealtime(),
            event.packageName?.toString(),
            event.className?.toString(),
        )
        // Window focus moves shortly after the event; read it once things settle.
        foregroundCheckJob?.cancel()
        foregroundCheckJob = scope.launch {
            delay(FOREGROUND_CHECK_DELAY_MS)
            foregroundAppPackage()?.let { controller?.onForegroundApp(it) }
        }
    }

    /** Package of the app in the foreground; see [ForegroundWindow.pick]. */
    @Suppress("DEPRECATION") // The node and window pools were removed in API 33.
    private suspend fun foregroundAppPackage(): String? = withContext(Dispatchers.Default) {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        try {
            val mapped = currentWindows.map(::toForegroundWindow)
            ForegroundWindow.pick(mapped)?.let(::readWindowPackage)
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                currentWindows.forEach { runCatching { it.recycle() } }
            }
        }
    }

    /** Visible application window packages, primary foreground first then PiP/split windows by layer. */
    @Suppress("DEPRECATION") // The node and window pools were removed in API 33.
    private suspend fun visibleAppPackages(): List<String> = withContext(Dispatchers.Default) {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        try {
            val mapped = currentWindows.map(::toForegroundWindow)
            val focusedOverlayLayer = mapped
                .filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.focused }
                .minOfOrNull { it.layer }
            val rootPackages = HashMap<Int, String?>()
            fun packageOf(window: AccessibilityWindowInfo): String? =
                rootPackages.getOrPut(window.id) { readWindowPackage(window) }
            val primary = ForegroundWindow.pick(mapped)?.let(::packageOf)
            buildList {
                if (!primary.isNullOrBlank()) add(primary)
                mapped
                    .filter {
                        it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                            !it.overlayChild &&
                            (focusedOverlayLayer == null || it.layer < focusedOverlayLayer)
                    }
                    .sortedByDescending { it.layer }
                    .mapNotNullTo(this) { packageOf(it.value) }
            }.distinct()
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                currentWindows.forEach { runCatching { it.recycle() } }
            }
        }
    }

    @Suppress("DEPRECATION") // The node pool was removed in API 33.
    private fun readWindowPackage(window: AccessibilityWindowInfo): String? {
        val root = runCatching { window.root }.getOrNull() ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                runCatching { root.recycle() }
            }
        }
    }

    private fun toForegroundWindow(window: AccessibilityWindowInfo): ForegroundWindow.Window<AccessibilityWindowInfo> {
        val inPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) window.isInPictureInPictureMode else false
        return ForegroundWindow.Window(
            value = window,
            type = window.type,
            focused = window.isFocused,
            layer = window.layer,
            pictureInPicture = inPip,
            overlayChild = isOverlayDescendant(window),
        )
    }

    @Suppress("DEPRECATION") // The window pool was removed in API 33.
    private fun isOverlayDescendant(window: AccessibilityWindowInfo): Boolean {
        var parent = runCatching { window.parent }.getOrNull()
        var hops = 0
        while (parent != null && hops++ < 8) {
            val isOverlay = parent.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            val next = if (isOverlay) null else runCatching { parent.parent }.getOrNull()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                runCatching { parent.recycle() }
            }
            if (isOverlay) return true
            parent = next
        }
        if (parent != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            runCatching { parent.recycle() }
        }
        return false
    }

    /** Windows that open and close are kept for the log of a stop; moved and resized ones are not. */
    private fun noteWindowsChange(event: AccessibilityEvent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val changes = event.windowChanges
        val added = changes and AccessibilityEvent.WINDOWS_CHANGE_ADDED != 0
        val removed = changes and AccessibilityEvent.WINDOWS_CHANGE_REMOVED != 0
        if (!added && !removed) return
        val now = SystemClock.elapsedRealtime()
        val windowId = event.windowId
        if (added) {
            pendingAddedWindows.remove(windowId)?.cancel()
            lateinit var job: Job
            job = scope.launch {
                try {
                    val (type, pkg) = readAddedWindowInfo(windowId)
                    stopDiagnostics.windowAdded(now, windowId, type, pkg)
                } finally {
                    if (pendingAddedWindows[windowId] === job) {
                        pendingAddedWindows.remove(windowId)
                    }
                }
            }
            pendingAddedWindows[windowId] = job
        }
        if (removed) {
            pendingAddedWindows.remove(windowId)?.cancel()
            stopDiagnostics.windowRemoved(now, windowId)
        }
    }

    @Suppress("DEPRECATION") // The window pool was removed in API 33.
    private suspend fun readAddedWindowInfo(windowId: Int): Pair<Int, String?> = withContext(Dispatchers.Default) {
        val currentWindows = runCatching { windows }.getOrNull().orEmpty()
        try {
            val window = currentWindows.firstOrNull { it.id == windowId }
            val type = window?.type ?: -1
            val pkg = window?.let(::readWindowPackage)
            type to pkg
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                currentWindows.forEach { runCatching { it.recycle() } }
            }
        }
    }

    private suspend fun classifySystemPackage(name: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val flags = packageManager.getApplicationInfo(name, 0).flags
            flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } catch (_: PackageManager.NameNotFoundException) {
            // Apps with a launcher icon are visible through the app's <queries>; most hidden ones are the system's own.
            hasSystemPackagePrefix(name)
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        BackgroundDiagnostics.update("accessibility_destroyed") { it.copy(serviceConnected = false) }
        // Still on the list: the system unbound the service; off it: someone turned the switch off.
        Log.i(TAG, stopDiagnostics.report(SystemClock.elapsedRealtime(), OverlayServiceStatus.isEnabled(this)))
        val connectionsAtStop = OverlayServiceStatus.connections
        // The service itself, not the application context: its resources keep the app's language for the text.
        val service = this
        Handler(Looper.getMainLooper()).postDelayed(
            {
                val enabled = if (OverlayServiceStatus.isEnabled(service)) "yes" else "no"
                val running = if (OverlayServiceStatus.running.value) "yes" else "no"
                Log.i(TAG, "${RECHECK_MS / 1000} s after the stop: on the enabled list: $enabled, running: $running")
                val followUp = StopFollowUp.after(
                    connectionsAtStop,
                    OverlayServiceStatus.connections,
                    ServiceOffNotification.allowed(service),
                )
                when (followUp) {
                    StopFollowUp.NOTIFY -> if (!ServiceOffNotification.show(service)) logNoNotification()
                    StopFollowUp.LOG_ONLY -> logNoNotification()
                    StopFollowUp.BACK -> Unit
                }
            },
            RECHECK_MS,
        )
        OverlayServiceStatus.disconnected(connection)
        BubbleKeepAliveService.keepAlive(this, false)
        foregroundCheckJob?.cancel()
        foregroundCheckJob = null
        pendingAddedWindows.values.forEach { it.cancel() }
        pendingAddedWindows.clear()
        controller?.stop()
        controller = null
        scope.cancel()
        super.onDestroy()
    }

    private fun logNoNotification() = Log.i(TAG, "No notification about the stop: notifications are off")

    private companion object {
        const val TAG = "ScreenlateService"
        const val FOREGROUND_CHECK_DELAY_MS = 250L
        const val RECHECK_MS = 3_000L
    }
}

private const val NON_STRUCTURAL_WINDOWS_CHANGES =
    AccessibilityEvent.WINDOWS_CHANGE_BOUNDS or
        AccessibilityEvent.WINDOWS_CHANGE_TITLE or
        AccessibilityEvent.WINDOWS_CHANGE_ACCESSIBILITY_FOCUSED

/**
 * True when a [AccessibilityEvent.TYPE_WINDOWS_CHANGED] event can change which application windows are visible.
 * Bounds-only updates (such as dragging the overlay bubble at 60-120 Hz) do not change package visibility.
 */
internal fun isStructuralWindowsChange(sdk: Int, windowChanges: Int): Boolean {
    if (sdk < Build.VERSION_CODES.P) return true
    if (windowChanges == 0) return true
    return (windowChanges and NON_STRUCTURAL_WINDOWS_CHANGES.inv()) != 0
}
