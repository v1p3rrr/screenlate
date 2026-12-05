package com.vpr.screenlate.core.common.diagnostics

/** No-op release mirror of the debug diagnostic state; call sites inline away in release builds. */
data class BackgroundDiagnosticState(
    val serviceConnected: Boolean = false,
    val keepAliveRequested: Boolean = false,
    val foregroundService: Boolean = false,
    val docked: Boolean = true,
    val scanOpen: Boolean = false,
    val scanSequence: Long = 0,
    val recognitionJobs: Int = 0,
    val catcherWidth: Int = 1,
    val catcherHeight: Int = 1,
    val catcherFlags: Int = 0,
    val popupVisible: Boolean = false,
    val catcherAttached: Boolean = false,
    val catcherActive: Boolean = false,
    val webViewPresent: Boolean = false,
    val activityResumed: Boolean = false,
    val textSource: String = "unknown",
    val ocrMode: String = "unknown",
    val reduceOcrLoad: Boolean = false,
    val hideOnOutsideTap: Boolean = false,
)
