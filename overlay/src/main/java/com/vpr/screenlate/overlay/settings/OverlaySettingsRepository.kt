package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.ocr.OcrEngines
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class DockSide {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
    ;

    /** At the top or bottom edge, where the dock moves along the screen's width. */
    val horizontal: Boolean get() = this == TOP || this == BOTTOM

    companion object {
        /**
         * Where a top or bottom dock goes when those edges are not allowed: the nearer side, at its end next to the old
         * edge. [position] is along the old edge; a side dock comes back unchanged.
         */
        fun sideFor(side: DockSide, position: Float): Pair<DockSide, Float> {
            if (!side.horizontal) return side to position
            val newSide = if (position < 0.5f) LEFT else RIGHT
            return newSide to if (side == TOP) 0f else 1f
        }
    }
}

enum class AimMode {
    /** Aim point floats above the finger so the finger does not cover the text. */
    ABOVE_FINGER,

    /** Aim point is the bubble center; useful near the bottom edge of the screen. */
    BUBBLE_CENTER,

    /** Aim point floats below the finger. */
    BELOW_FINGER,
}

/** Where the text under the bubble comes from. */
enum class TextSource {
    /** Text recognition on a screenshot. */
    SCREEN,

    /** The app's own text when it exposes character positions, text recognition otherwise. */
    APP_TEXT,

    /** Only the app's own text: no screenshot and no recognition, for weak devices and e-ink readers. */
    APP_TEXT_ONLY,
}

/** Extra Lens requests for small text, which Lens skips in a full-screen image but reads in a crop. */
enum class SmallTextMode {
    OFF,

    /** A band of the screen is recognized again when the aim rests where nothing was found. */
    ON_DEMAND,

    /** All bands are recognized with every scan. */
    ALWAYS,
}

/**
 * @property dockPosition where the docked bubble sits along its edge: a fraction of the screen height at the sides, of
 *   its width at the top and bottom.
 * @property dockTopBottom the bubble may also dock at the top and bottom edges.
 * @property hideAfterAdd the popup closes once ➕ has added the shown word to Anki.
 * @property hideOffWord the popup closes when the moving aim leaves the word for a place without text.
 * @property hideOnOutsideTap the popup closes when the screen outside it is tapped, consuming that touch.
 * @property hiddenPackages apps in which the bubble is hidden.
 * @property showSourceText the popup starts with the recognized text; off, it starts with the first entry.
 * @property ocrSaving the device reads the whole screen only when cloud recognition is late or fails.
 * @property keepAlive the service holds a foreground notification so the phone stops the app less often.
 */
data class OverlaySettings(
    val bubbleVisible: Boolean = true,
    val dockSide: DockSide = DockSide.RIGHT,
    val dockPosition: Float = 0.45f,
    val dockTopBottom: Boolean = false,
    val aimMode: AimMode = AimMode.ABOVE_FINGER,
    val aimCycle: Set<AimMode> = DEFAULT_AIM_CYCLE,
    val highlightWord: Boolean = true,
    val haptics: Boolean = false,
    val hiddenPackages: Set<String> = emptySet(),
    val textSource: TextSource = TextSource.SCREEN,
    val bubbleSizeDp: Int = DEFAULT_BUBBLE_DP,
    val smallText: SmallTextMode = SmallTextMode.OFF,
    val showSourceText: Boolean = true,
    val ocrEngines: OcrEngines = OcrEngines.BOTH,
    val ocrSaving: Boolean = false,
    val multiWindowCapture: Boolean = false,
    val keepAlive: Boolean = false,
    val hideAfterAdd: Boolean = false,
    val hideOffWord: Boolean = false,
    val hideOnOutsideTap: Boolean = false,
    val bubbleUseAppColor: Boolean = true,
    val bubbleCustomColor: Int = DEFAULT_BUBBLE_COLOR,
    val diagnosticsHud: Boolean = false,
    val videoAutoPause: Boolean = false,
    val videoAutoResume: Boolean = false,
) {
    /** Effective OCR engines to use, coercing to [OcrEngines.DEVICE] when [offline] is true. */
    fun effectiveOcrEngines(offline: Boolean): OcrEngines = if (offline) OcrEngines.DEVICE else ocrEngines

    /** Advances in enum order, starting at the first checked mode when the current mode is outside the cycle. */
    fun nextAimMode(): AimMode {
        val cycle = aimCycle.takeIf { it.size >= 2 } ?: DEFAULT_AIM_CYCLE
        val ordered = AimMode.entries.filter(cycle::contains)
        return ordered[(ordered.indexOf(aimMode) + 1) % ordered.size]
    }

    companion object {
        val DEFAULT_AIM_CYCLE: Set<AimMode> = setOf(AimMode.ABOVE_FINGER, AimMode.BUBBLE_CENTER)
        const val DEFAULT_BUBBLE_DP = 48
        const val MIN_BUBBLE_DP = 36
        const val MAX_BUBBLE_DP = 64
        const val DEFAULT_BUBBLE_COLOR = 0xFF7C5CFF.toInt()
    }
}

@Singleton
class OverlaySettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private data class RawOverlaySettings(
        val bubbleVisible: Boolean?,
        val dockSide: String?,
        val dockPosition: Float?,
        val dockTopBottom: Boolean?,
        val aimMode: String?,
        val aimCycle: Set<String>?,
        val highlightWord: Boolean?,
        val haptics: Boolean?,
        val hiddenPackages: Set<String>?,
        val textSource: String?,
        val bubbleSizeDp: Int?,
        val smallText: String?,
        val showSourceText: Boolean?,
        val ocrEngines: String?,
        val ocrSaving: Boolean?,
        val multiWindowCapture: Boolean?,
        val keepAlive: Boolean?,
        val hideAfterAdd: Boolean?,
        val hideOffWord: Boolean?,
        val hideOnOutsideTap: Boolean?,
        val bubbleUseAppColor: Boolean?,
        val bubbleCustomColor: Int?,
        val diagnosticsHud: Boolean?,
        val videoAutoPause: Boolean?,
        val videoAutoResume: Boolean?,
    )

    private fun readRaw(prefs: Preferences) = RawOverlaySettings(
        bubbleVisible = prefs[BUBBLE_VISIBLE],
        dockSide = prefs[DOCK_SIDE],
        dockPosition = prefs[DOCK_POSITION],
        dockTopBottom = prefs[DOCK_TOP_BOTTOM],
        aimMode = prefs[AIM_MODE],
        aimCycle = prefs[AIM_CYCLE],
        highlightWord = prefs[HIGHLIGHT_WORD],
        haptics = prefs[HAPTICS],
        hiddenPackages = prefs[HIDDEN_PACKAGES],
        textSource = prefs[TEXT_SOURCE],
        bubbleSizeDp = prefs[BUBBLE_SIZE],
        smallText = prefs[SMALL_TEXT],
        showSourceText = prefs[SHOW_SOURCE_TEXT],
        ocrEngines = prefs[OCR_ENGINES],
        ocrSaving = prefs[OCR_SAVING],
        multiWindowCapture = prefs[MULTI_WINDOW_CAPTURE],
        keepAlive = prefs[KEEP_ALIVE],
        hideAfterAdd = prefs[HIDE_AFTER_ADD],
        hideOffWord = prefs[HIDE_OFF_WORD],
        hideOnOutsideTap = prefs[HIDE_ON_OUTSIDE_TAP],
        bubbleUseAppColor = prefs[BUBBLE_USE_APP_COLOR],
        bubbleCustomColor = prefs[BUBBLE_CUSTOM_COLOR],
        diagnosticsHud = prefs[DIAGNOSTICS_HUD],
        videoAutoPause = prefs[VIDEO_AUTO_PAUSE],
        videoAutoResume = prefs[VIDEO_AUTO_RESUME],
    )

    private fun decodeRaw(raw: RawOverlaySettings): OverlaySettings {
        val defaults = DEFAULTS
        val dockTopBottom = raw.dockTopBottom ?: defaults.dockTopBottom
        val storedSide = raw.dockSide?.let { stored -> DockSide.entries.firstOrNull { it.name == stored } }
            ?: defaults.dockSide
        // A restored backup may hold a top dock without the switch that allows it.
        val (dockSide, dockPosition) = (raw.dockPosition ?: defaults.dockPosition).let { position ->
            if (dockTopBottom) storedSide to position else DockSide.sideFor(storedSide, position)
        }
        return OverlaySettings(
            bubbleVisible = raw.bubbleVisible ?: defaults.bubbleVisible,
            dockSide = dockSide,
            dockPosition = dockPosition,
            dockTopBottom = dockTopBottom,
            aimMode = raw.aimMode?.let { stored -> AimMode.entries.firstOrNull { it.name == stored } }
                ?: defaults.aimMode,
            aimCycle = decodeAimCycle(raw.aimCycle),
            highlightWord = raw.highlightWord ?: defaults.highlightWord,
            haptics = raw.haptics ?: defaults.haptics,
            hiddenPackages = raw.hiddenPackages ?: defaults.hiddenPackages,
            textSource = raw.textSource?.let { stored -> TextSource.entries.firstOrNull { it.name == stored } }
                ?: defaults.textSource,
            bubbleSizeDp = (raw.bubbleSizeDp ?: defaults.bubbleSizeDp)
                .coerceIn(OverlaySettings.MIN_BUBBLE_DP, OverlaySettings.MAX_BUBBLE_DP),
            smallText = raw.smallText?.let { stored -> SmallTextMode.entries.firstOrNull { it.name == stored } }
                ?: defaults.smallText,
            showSourceText = raw.showSourceText ?: defaults.showSourceText,
            ocrEngines = raw.ocrEngines?.let { stored -> OcrEngines.entries.firstOrNull { it.name == stored } }
                ?: defaults.ocrEngines,
            ocrSaving = raw.ocrSaving ?: defaults.ocrSaving,
            multiWindowCapture = raw.multiWindowCapture ?: defaults.multiWindowCapture,
            keepAlive = raw.keepAlive ?: defaults.keepAlive,
            hideAfterAdd = raw.hideAfterAdd ?: defaults.hideAfterAdd,
            hideOffWord = raw.hideOffWord ?: defaults.hideOffWord,
            hideOnOutsideTap = raw.hideOnOutsideTap ?: defaults.hideOnOutsideTap,
            bubbleUseAppColor = raw.bubbleUseAppColor ?: defaults.bubbleUseAppColor,
            bubbleCustomColor = raw.bubbleCustomColor ?: defaults.bubbleCustomColor,
            diagnosticsHud = raw.diagnosticsHud ?: defaults.diagnosticsHud,
            videoAutoPause = raw.videoAutoPause ?: defaults.videoAutoPause,
            videoAutoResume = raw.videoAutoResume ?: defaults.videoAutoResume,
        )
    }

    private val readOverlaySettings: (Preferences) -> OverlaySettings = { prefs ->
        decodeRaw(readRaw(prefs))
    }

    val settings: Flow<OverlaySettings> = dataStore.data
        .map(::readRaw)
        .distinctUntilChanged()
        .map(::decodeRaw)
        .distinctUntilChanged()

    /** Whether the bubble is set to show, narrowed to avoid waking on unrelated preference writes. */
    val bubbleVisible: Flow<Boolean> = dataStore.data.map { it[BUBBLE_VISIBLE] ?: DEFAULTS.bubbleVisible }.distinctUntilChanged()

    /** The settings as last read, for a screen's first frame; null before the first read. */
    val cachedSettings: OverlaySettings? get() = dataStore.cached(readOverlaySettings)

    suspend fun setBubbleVisible(visible: Boolean) {
        dataStore.edit { it[BUBBLE_VISIBLE] = visible }
    }

    suspend fun setDock(side: DockSide, position: Float) {
        dataStore.edit {
            it[DOCK_SIDE] = side.name
            it[DOCK_POSITION] = position.coerceIn(0f, 1f)
        }
    }

    /** Turned off, a top or bottom dock moves to the nearer side. */
    suspend fun setDockTopBottom(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[DOCK_TOP_BOTTOM] = enabled
            if (enabled) return@edit
            val side = prefs[DOCK_SIDE]?.let { stored -> DockSide.entries.firstOrNull { it.name == stored } } ?: return@edit
            val (newSide, position) = DockSide.sideFor(side, prefs[DOCK_POSITION] ?: OverlaySettings().dockPosition)
            prefs[DOCK_SIDE] = newSide.name
            prefs[DOCK_POSITION] = position
        }
    }

    suspend fun setHideAfterAdd(enabled: Boolean) {
        dataStore.edit { it[HIDE_AFTER_ADD] = enabled }
    }

    suspend fun setHideOffWord(enabled: Boolean) {
        dataStore.edit { it[HIDE_OFF_WORD] = enabled }
    }

    suspend fun setHideOnOutsideTap(enabled: Boolean) {
        dataStore.edit { it[HIDE_ON_OUTSIDE_TAP] = enabled }
    }

    suspend fun setAimMode(mode: AimMode) {
        dataStore.edit { it[AIM_MODE] = mode.name }
    }

    suspend fun toggleAimCycle(mode: AimMode) {
        dataStore.edit { prefs ->
            val current = readAimCycle(prefs)
            val next = if (mode in current) current - mode else current + mode
            if (next.size >= 2) prefs[AIM_CYCLE] = next.mapTo(mutableSetOf(), AimMode::name)
        }
    }

    private fun readAimCycle(prefs: Preferences): Set<AimMode> = decodeAimCycle(prefs[AIM_CYCLE])

    private fun decodeAimCycle(stored: Set<String>?): Set<AimMode> =
        stored?.let { values -> AimMode.entries.filter { it.name in values }.toSet() }
            ?.takeIf { it.size >= 2 } ?: OverlaySettings.DEFAULT_AIM_CYCLE

    suspend fun setHighlightWord(enabled: Boolean) {
        dataStore.edit { it[HIGHLIGHT_WORD] = enabled }
    }

    suspend fun setHaptics(enabled: Boolean) {
        dataStore.edit { it[HAPTICS] = enabled }
    }

    suspend fun setTextSource(source: TextSource) {
        dataStore.edit { it[TEXT_SOURCE] = source.name }
    }

    suspend fun setBubbleSize(dp: Int) {
        dataStore.edit { it[BUBBLE_SIZE] = dp.coerceIn(OverlaySettings.MIN_BUBBLE_DP, OverlaySettings.MAX_BUBBLE_DP) }
    }

    suspend fun setSmallText(mode: SmallTextMode) {
        dataStore.edit { it[SMALL_TEXT] = mode.name }
    }

    suspend fun setShowSourceText(enabled: Boolean) {
        dataStore.edit { it[SHOW_SOURCE_TEXT] = enabled }
    }

    suspend fun setOcrEngines(engines: OcrEngines) {
        dataStore.edit { it[OCR_ENGINES] = engines.name }
    }

    suspend fun setOcrSaving(enabled: Boolean) {
        dataStore.edit { it[OCR_SAVING] = enabled }
    }

    suspend fun setMultiWindowCapture(enabled: Boolean) {
        dataStore.edit { it[MULTI_WINDOW_CAPTURE] = enabled }
    }

    suspend fun setKeepAlive(enabled: Boolean) {
        dataStore.edit { it[KEEP_ALIVE] = enabled }
    }

    suspend fun setDockSide(side: DockSide) {
        dataStore.edit { it[DOCK_SIDE] = side.name }
    }

    suspend fun setHidden(packageName: String, hidden: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[HIDDEN_PACKAGES].orEmpty()
            prefs[HIDDEN_PACKAGES] = if (hidden) current + packageName else current - packageName
        }
    }

    suspend fun setBubbleUseAppColor(useApp: Boolean) {
        dataStore.edit { it[BUBBLE_USE_APP_COLOR] = useApp }
    }

    suspend fun setBubbleCustomColor(color: Int) {
        dataStore.edit { it[BUBBLE_CUSTOM_COLOR] = color }
    }

    suspend fun setDiagnosticsHud(enabled: Boolean) {
        dataStore.edit { it[DIAGNOSTICS_HUD] = enabled }
    }

    suspend fun setVideoAutoPause(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[VIDEO_AUTO_PAUSE] = enabled
            if (enabled && prefs[VIDEO_AUTO_RESUME] == null) {
                prefs[VIDEO_AUTO_RESUME] = true
            }
        }
    }

    suspend fun setVideoAutoResume(enabled: Boolean) {
        dataStore.edit { it[VIDEO_AUTO_RESUME] = enabled }
    }

    companion object {
        const val VIDEO_AUTO_RESUME_TOUCHED_KEY = "popup_video_auto_resume_touched"

        private val DEFAULTS = OverlaySettings()

        private val BUBBLE_VISIBLE = booleanPreferencesKey("overlay_bubble_visible")
        private val DOCK_SIDE = stringPreferencesKey("overlay_dock_side")
        // The key keeps its first name, from when the bubble docked only at the sides.
        private val DOCK_POSITION = floatPreferencesKey("overlay_dock_y")
        private val DOCK_TOP_BOTTOM = booleanPreferencesKey("overlay_dock_top_bottom")
        private val AIM_MODE = stringPreferencesKey("overlay_aim_mode")
        private val AIM_CYCLE = stringSetPreferencesKey("overlay_aim_cycle")
        private val HIGHLIGHT_WORD = booleanPreferencesKey("overlay_highlight_word")
        private val HAPTICS = booleanPreferencesKey("overlay_haptics")
        private val HIDDEN_PACKAGES = stringSetPreferencesKey("overlay_hidden_packages")
        private val TEXT_SOURCE = stringPreferencesKey("overlay_text_source")
        private val BUBBLE_SIZE = intPreferencesKey("overlay_bubble_size_dp")
        private val SMALL_TEXT = stringPreferencesKey("overlay_small_text")
        private val SHOW_SOURCE_TEXT = booleanPreferencesKey("overlay_show_source_text")
        private val OCR_ENGINES = stringPreferencesKey("overlay_ocr_engines")
        private val OCR_SAVING = booleanPreferencesKey("overlay_ocr_saving")
        private val MULTI_WINDOW_CAPTURE = booleanPreferencesKey("overlay_multi_window_capture")
        private val KEEP_ALIVE = booleanPreferencesKey("overlay_keep_alive")
        private val HIDE_AFTER_ADD = booleanPreferencesKey("popup_hide_after_add")
        private val HIDE_OFF_WORD = booleanPreferencesKey("popup_hide_off_word")
        private val HIDE_ON_OUTSIDE_TAP = booleanPreferencesKey("popup_hide_outside_tap")
        private val BUBBLE_USE_APP_COLOR = booleanPreferencesKey("overlay_bubble_use_app_color")
        private val BUBBLE_CUSTOM_COLOR = intPreferencesKey("overlay_bubble_custom_color")
        private val DIAGNOSTICS_HUD = booleanPreferencesKey("overlay_diagnostics_hud")
        private val VIDEO_AUTO_PAUSE = booleanPreferencesKey("popup_video_auto_pause")
        private val VIDEO_AUTO_RESUME = booleanPreferencesKey("popup_video_auto_resume")
    }
}
