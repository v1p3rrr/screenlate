package com.vpr.screenlate.overlay.ui

import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import com.vpr.screenlate.core.common.log.Log

/** Layout params for our overlay windows and adding them. Positions are absolute screen coordinates. */
object OverlayWindows {

    /** A window of a group added by [addAll]: [add] tells whether it was added, [remove] takes it away again. */
    class Entry(val add: () -> Boolean, val remove: () -> Unit)

    /**
     * Adds a window; false when the system no longer takes the service's window token. The system drops the token as
     * soon as it unbinds the service (turned off, or paused while a UiAutomation is connected), and the service learns
     * of it only later, in `onDestroy`: a window added in between fails with [WindowManager.BadTokenException]. Other
     * failures are passed on.
     */
    fun add(windowManager: WindowManager, view: View, params: LayoutParams): Boolean = try {
        windowManager.addView(view, params)
        true
    } catch (e: WindowManager.BadTokenException) {
        Log.w(TAG, "Window not added, the system is unbinding the service: ${e.message}")
        false
    }

    /**
     * Adds [windows] in order, the bottom one first. When one cannot be added, removes those added before it, the
     * newest first, and returns false: the overlay shows whole or not at all.
     */
    fun addAll(vararg windows: Entry): Boolean {
        for ((index, window) in windows.withIndex()) {
            if (window.add()) continue
            for (added in index - 1 downTo 0) windows[added].remove()
            return false
        }
        return true
    }

    fun bubbleParams(size: Int): LayoutParams = base(
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL,
    ).apply {
        width = size
        height = size
    }

    fun layerParams(): LayoutParams = base(
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
    ).apply {
        width = LayoutParams.MATCH_PARENT
        height = LayoutParams.MATCH_PARENT
    }

    fun popupParams(): LayoutParams = base(
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL,
    )

    /**
     * Full-screen transparent backdrop placed behind the popup when outside-tap dismissal is enabled. Starts hidden
     * and untouchable so touches pass through whenever the popup is closed or the option is off.
     */
    fun outsideCatcherParams(): LayoutParams = base(
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
    ).apply {
        width = 1
        height = 1
    }

    /**
     * The held bubble's menu: focused, for Back, and touch modal, so every touch on the screen reaches it and one
     * outside closes it; no keyboard of its own. Hardware drawn for its shadow.
     */
    fun menuParams(): LayoutParams = base(
        LayoutParams.FLAG_ALT_FOCUSABLE_IM or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or LayoutParams.FLAG_HARDWARE_ACCELERATED,
    )

    /** Focusable, full-screen window for selecting text without the keyboard. */
    fun selectionParams(): LayoutParams = base(
        LayoutParams.FLAG_ALT_FOCUSABLE_IM or LayoutParams.FLAG_HARDWARE_ACCELERATED,
    ).apply {
        width = LayoutParams.MATCH_PARENT
        height = LayoutParams.MATCH_PARENT
    }

    /**
     * Full-screen focusable modal window for the popup sentence editor. Omits [LayoutParams.FLAG_LAYOUT_NO_LIMITS] so
     * Android dispatches system-bar and IME insets and resizes the window above the soft keyboard in manual edit mode.
     */
    @Suppress("DEPRECATION")
    fun sentenceEditorParams(keyboardInput: Boolean = false): LayoutParams = LayoutParams(
        LayoutParams.MATCH_PARENT,
        LayoutParams.MATCH_PARENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        (if (keyboardInput) 0 else LayoutParams.FLAG_ALT_FOCUSABLE_IM) or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        softInputMode = if (keyboardInput) {
            LayoutParams.SOFT_INPUT_ADJUST_RESIZE or LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            LayoutParams.SOFT_INPUT_ADJUST_RESIZE or LayoutParams.SOFT_INPUT_STATE_HIDDEN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Span edge-to-edge so the scrim fills behind system bars; SentenceEditorOverlay pads once by insets.
            setFitInsetsTypes(0)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setCanPlayMoveAnimation(false)
    }

    /** Full-screen, touchable, without keyboard focus: the crop editor. */
    fun editorParams(): LayoutParams = base(LayoutParams.FLAG_NOT_FOCUSABLE).apply {
        width = LayoutParams.MATCH_PARENT
        height = LayoutParams.MATCH_PARENT
    }

    /** Draggable floating capture bar for deferred note screenshots. */
    fun floatingBarParams(): LayoutParams = base(
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_HARDWARE_ACCELERATED,
    )

    /** Temporary 1×1 focusable probe used on Android 10+ to read clipboard images from an overlay. */
    fun clipboardProbeParams(): LayoutParams = base(
        LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_ALT_FOCUSABLE_IM,
    ).apply {
        width = 1
        height = 1
    }

    private fun base(flags: Int): LayoutParams = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // A window that moves and changes size in one update would glide to its new place for about 400 ms. The bubble
        // never updates its window so (BubbleWindowMover); on Android 14 and later no overlay window glides at all.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setCanPlayMoveAnimation(false)
    }

    private const val TAG = "OverlayWindows"
}
