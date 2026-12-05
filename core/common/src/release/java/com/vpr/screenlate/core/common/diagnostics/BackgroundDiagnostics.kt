package com.vpr.screenlate.core.common.diagnostics

import android.content.Context

/** No-op release stub: background monitoring lives only in the debug source set. */
object BackgroundDiagnostics {
    val isEnabled: Boolean get() = false

    fun install(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    inline fun update(
        @Suppress("UNUSED_PARAMETER") event: String,
        @Suppress("UNUSED_PARAMETER") change: (BackgroundDiagnosticState) -> BackgroundDiagnosticState,
    ) = Unit

    fun event(@Suppress("UNUSED_PARAMETER") event: String) = Unit

    fun sampleForExport() = Unit
}
