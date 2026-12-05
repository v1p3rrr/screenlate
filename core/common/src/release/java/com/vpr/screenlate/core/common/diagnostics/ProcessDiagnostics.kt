package com.vpr.screenlate.core.common.diagnostics

import android.content.ComponentCallbacks2

enum class OverlayLifecycleState {
    IDLE,
    SCANNING,
    OCR,
    LOOKUP,
    TRANSLATE,
}

data class TrimMemoryEvent(
    val level: Int,
    val timestamp: Long,
)

data class ProcessDiagnosticSnapshot(
    val totalPssMb: Long,
    val dalvikPssMb: Long,
    val nativePssMb: Long,
    val otherPssMb: Long,
    val heapUsedMb: Long,
    val heapMaxMb: Long,
    val nativeAllocatedMb: Long,
    val cpuTimeMs: Long,
    val state: OverlayLifecycleState,
    val lastTrim: TrimMemoryEvent?,
)

/** No-op release stub: process memory/CPU sampling lives only in the debug source set. */
object ProcessDiagnostics {
    val state: OverlayLifecycleState get() = OverlayLifecycleState.IDLE
    val lastTrim: TrimMemoryEvent? get() = null

    fun setLifecycleState(@Suppress("UNUSED_PARAMETER") newState: OverlayLifecycleState) = Unit

    fun recordTrimMemory(
        @Suppress("UNUSED_PARAMETER") level: Int,
        @Suppress("UNUSED_PARAMETER") timestamp: Long = 0L,
    ) = Unit

    fun resetForTest() = Unit

    fun snapshot(): ProcessDiagnosticSnapshot = ZERO_SNAPSHOT

    @Suppress("DEPRECATION")
    fun trimLevelName(level: Int): String = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "RUNNING_MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "RUNNING_LOW"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "RUNNING_CRITICAL"
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> "UI_HIDDEN"
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> "BACKGROUND"
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "COMPLETE"
        else -> "LEVEL_$level"
    }

    private val ZERO_SNAPSHOT = ProcessDiagnosticSnapshot(
        totalPssMb = 0L,
        dalvikPssMb = 0L,
        nativePssMb = 0L,
        otherPssMb = 0L,
        heapUsedMb = 0L,
        heapMaxMb = 0L,
        nativeAllocatedMb = 0L,
        cpuTimeMs = 0L,
        state = OverlayLifecycleState.IDLE,
        lastTrim = null,
    )
}
