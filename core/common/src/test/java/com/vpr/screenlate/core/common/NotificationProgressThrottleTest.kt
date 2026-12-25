package com.vpr.screenlate.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NotificationProgressThrottleTest {
    @Test
    fun `passes stage changes immediately, deduplicates indeterminate, and throttles determinate updates`() {
        var now = 1_000L
        val throttle = NotificationProgressThrottle(minIntervalMs = 500L, nowMs = { now })

        // First indeterminate stage passes once; repeats are suppressed.
        assertThat(throttle.shouldNotify(stage = 0, percent = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 0, percent = -1)).isFalse()

        // Switching to determinate stage passes immediately.
        assertThat(throttle.shouldNotify(stage = 1, percent = 10)).isTrue()
        // Same percent is skipped even after interval.
        now += 600L
        assertThat(throttle.shouldNotify(stage = 1, percent = 10)).isFalse()
        // Different percent within 500ms of last emitted (last emitted at 1000L, now is 1600L -> passes!).
        assertThat(throttle.shouldNotify(stage = 1, percent = 12)).isTrue()
        // Rapid bump 100ms later is throttled.
        now += 100L
        assertThat(throttle.shouldNotify(stage = 1, percent = 15)).isFalse()
        // Reaching 100% passes immediately without waiting for interval; repeated 100% does not.
        assertThat(throttle.shouldNotify(stage = 1, percent = 100)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, percent = 100)).isFalse()
        // Switching from determinate back to indeterminate within the same stage passes once.
        assertThat(throttle.shouldNotify(stage = 1, percent = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 1, percent = -1)).isFalse()

        // Transitioning to validating stage passes immediately.
        assertThat(throttle.shouldNotify(stage = 2, percent = -1)).isTrue()
        assertThat(throttle.shouldNotify(stage = 2, percent = -1)).isFalse()
    }
}
