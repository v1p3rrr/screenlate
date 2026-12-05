package com.vpr.screenlate.overlay.ui

import android.content.Context
import android.view.WindowManager

/** No-op release stub: floating diagnostics HUD lives only in the debug source set. */
class DiagnosticsHud(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") windowManager: WindowManager,
    @Suppress("UNUSED_PARAMETER") onClose: (() -> Unit)? = null,
) {
    fun show() = Unit
    fun hide() = Unit
}
