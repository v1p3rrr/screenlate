package com.vpr.screenlate.core.common

import android.os.SystemClock

/**
 * Throttles foreground notification progress updates to avoid system rate-limiting and Binder churn:
 * passes immediately on stage changes, deduplicates repeated indeterminate updates, and limits determinate
 * percentage updates to at most one per [minIntervalMs] (except reaching 100%).
 */
class NotificationProgressThrottle(
    private val minIntervalMs: Long = DEFAULT_INTERVAL_MS,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private var lastAtMs: Long = Long.MIN_VALUE
    private var lastStage: Int = Int.MIN_VALUE
    private var lastPercent: Int = Int.MIN_VALUE

    /** Returns true when a notification update for ([stage], [percent]) should be posted. Pass `< 0` for indeterminate. */
    fun shouldNotify(stage: Int, percent: Int): Boolean {
        val normalized = if (percent < 0) -1 else percent.coerceIn(0, 100)
        val now = nowMs()
        if (stage != lastStage) {
            lastStage = stage
            lastPercent = normalized
            lastAtMs = now
            return true
        }
        if (normalized < 0) {
            if (lastPercent < 0) return false
            lastPercent = -1
            lastAtMs = now
            return true
        }
        if (normalized == lastPercent) return false
        if (lastAtMs != Long.MIN_VALUE && now - lastAtMs < minIntervalMs && normalized < 100) {
            return false
        }
        lastPercent = normalized
        lastAtMs = now
        return true
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 500L
    }
}
