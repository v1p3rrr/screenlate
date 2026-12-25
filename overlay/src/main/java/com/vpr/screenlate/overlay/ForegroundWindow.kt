package com.vpr.screenlate.overlay

import android.view.accessibility.AccessibilityWindowInfo

/** Which accessibility window belongs to the app in the foreground. */
internal object ForegroundWindow {

    class Window<T>(
        val value: T,
        val type: Int,
        val focused: Boolean,
        val layer: Int,
        val pictureInPicture: Boolean,
        val overlayChild: Boolean = false,
    )

    /**
     * The focused application window; system UI, keyboards and overlays are not applications. Sub-panels owned by an
     * accessibility overlay (e.g., `EditText` insertion/selection handles and floating toolbars, which AOSP exposes as
     * `TYPE_APPLICATION` layered above the overlay) are ignored. While an accessibility overlay holds focus (the bubble
     * menu, also after Home), the topmost real application window below it counts instead, leaving out PiP windows.
     */
    fun <T> pick(windows: List<Window<T>>): T? {
        val focusedOverlayLayer = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.focused }
            .minOfOrNull { it.layer }
        val apps = windows.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                !it.overlayChild &&
                (focusedOverlayLayer == null || it.layer < focusedOverlayLayer)
        }
        apps.firstOrNull { it.focused }?.let { return it.value }
        if (focusedOverlayLayer == null) return null
        return apps.filterNot { it.pictureInPicture }.maxByOrNull { it.layer }?.value
    }
}
