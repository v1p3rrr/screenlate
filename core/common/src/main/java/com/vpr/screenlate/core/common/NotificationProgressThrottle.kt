package com.vpr.screenlate.core.common

import android.os.SystemClock

/**
 * Throttles foreground notification progress updates to avoid system rate-limiting and Binder churn:
 * passes immediately on stage changes, deduplicates repeated indeterminate updates, and limits determinate
 * progress updates to at most one per [minIntervalMs] (except reaching [maxProgress]).
 */
class NotificationProgressThrottle(
    private val minIntervalMs: Long = DEFAULT_INTERVAL_MS,
    private val maxProgress: Int = DEFAULT_MAX_PROGRESS,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    init {
        require(maxProgress > 0) { "maxProgress must be positive" }
    }
    private var lastAtMs: Long = Long.MIN_VALUE
    private var lastStage: Int = Int.MIN_VALUE
    private var lastProgress: Int = Int.MIN_VALUE

    /** Returns true when a notification update for ([stage], [progress]) should be posted. Pass `< 0` for indeterminate. */
    fun shouldNotify(stage: Int, progress: Int): Boolean {
        val normalized = if (progress < 0) -1 else progress.coerceIn(0, maxProgress)
        val now = nowMs()
        if (stage != lastStage) {
            lastStage = stage
            lastProgress = normalized
            lastAtMs = now
            return true
        }
        if (normalized < 0) {
            if (lastProgress < 0) return false
            lastProgress = -1
            lastAtMs = now
            return true
        }
        if (normalized == lastProgress) return false
        if (lastAtMs != Long.MIN_VALUE &&
            now - lastAtMs < minIntervalMs &&
            normalized in (lastProgress + 1) until maxProgress
        ) {
            return false
        }
        lastProgress = normalized
        lastAtMs = now
        return true
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 500L
        const val DEFAULT_MAX_PROGRESS = 100
    }
}
