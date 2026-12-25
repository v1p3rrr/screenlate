package com.vpr.screenlate.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NotificationProgressThrottleTest {
    @Test
    fun `passes stage changes immediately, deduplicates indeterminate, and throttles determinate updates`() {
        var now = 1_000L
        val throttle = NotificationProgressThrottle(minIntervalMs = 500L, nowMs = { now })

        // First indeterminate stage passes once; repeats are suppressed.
        assertThat(throttle.shouldNotify(stage = 0, progress = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 0, progress = -1)).isFalse()

        // Switching to determinate stage passes immediately.
        assertThat(throttle.shouldNotify(stage = 1, progress = 10)).isTrue()
        // Same progress is skipped even after interval.
        now += 600L
        assertThat(throttle.shouldNotify(stage = 1, progress = 10)).isFalse()
        // Different progress after 500ms interval passes.
        assertThat(throttle.shouldNotify(stage = 1, progress = 12)).isTrue()
        // Rapid bump 100ms later is throttled.
        now += 100L
        assertThat(throttle.shouldNotify(stage = 1, progress = 15)).isFalse()
        // Reaching 100% passes immediately without waiting for interval; repeated 100% does not.
        assertThat(throttle.shouldNotify(stage = 1, progress = 100)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, progress = 100)).isFalse()
        // Switching from determinate back to indeterminate within the same stage passes once.
        assertThat(throttle.shouldNotify(stage = 1, progress = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, progress = -1)).isFalse()

        // Transitioning to validating stage passes immediately.
        assertThat(throttle.shouldNotify(stage = 2, progress = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 2, progress = -1)).isFalse()
    }

    @Test
    fun `supports custom maxProgress permille scale for large archives`() {
        var now = 1_000L
        val throttle = NotificationProgressThrottle(minIntervalMs = 500L, maxProgress = 1_000, nowMs = { now })

        assertThat(throttle.shouldNotify(stage = 1, progress = 0)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, progress = 0)).isFalse()
        // Sub-percent step (1 permille = 0.1%) passes after throttle window.
        now += 500L
        assertThat(throttle.shouldNotify(stage = 1, progress = 1)).isTrue()
        // 100 out of 1000 is 10%, NOT completion, so rapid update is still throttled.
        now += 100L
        assertThat(throttle.shouldNotify(stage = 1, progress = 100)).isFalse()
        // Reaching maxProgress (1000) passes immediately.
        assertThat(throttle.shouldNotify(stage = 1, progress = 1_000)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, progress = 1_000)).isFalse()
        // Progress regression (e.g., download restart from 0 after 100%) passes immediately without waiting.
        now += 50L
        assertThat(throttle.shouldNotify(stage = 1, progress = 0)).isTrue()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-positive maxProgress`() {
        NotificationProgressThrottle(maxProgress = 0)
    }
}
