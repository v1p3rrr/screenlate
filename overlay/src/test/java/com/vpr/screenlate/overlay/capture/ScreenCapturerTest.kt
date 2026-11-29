package com.vpr.screenlate.overlay.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.Executor
import org.junit.Test
import sun.misc.Unsafe

class ScreenCapturerTest {

    private class StubAccessibilityService : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
        override fun onInterrupt() {}
    }

    private fun unsafe(): Unsafe =
        Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe

    @Test
    fun `capturer factory uses accessibility screenshots starting at API 30`() {
        val service = unsafe().allocateInstance(StubAccessibilityService::class.java) as AccessibilityService
        val executor = Executor { it.run() }
        assertThat(ScreenCapturer.create(service, executor, 24)).isInstanceOf(LegacyMediaProjectionCapturer::class.java)
        assertThat(ScreenCapturer.create(service, executor, 29)).isInstanceOf(LegacyMediaProjectionCapturer::class.java)
        assertThat(ScreenCapturer.create(service, executor, 30)).isInstanceOf(ModernAccessibilityCapturer::class.java)
        assertThat(ScreenCapturer.create(service, executor, 34)).isInstanceOf(ModernAccessibilityCapturer::class.java)
    }

    @Test
    fun `capture exceptions carry descriptive messages`() {
        val consentDenied = CaptureException.ConsentDenied()
        assertThat(consentDenied.message).isEqualTo("Screenshot consent was not granted")

        val secureWindow = CaptureException.SecureWindow()
        assertThat(secureWindow.message).isEqualTo("The app blocks screenshots")

        val failed = CaptureException.Failed(42)
        assertThat(failed.message).isEqualTo("Screenshot failed with code 42")
    }

    @Test
    fun `single fullscreen app stays on single-window capture even when own windows exist`() {
        val windows = listOf(
            appWindow(pkg = "org.example.reader"),
            appWindow(pkg = "com.vpr.screenlate"),
        )
        assertThat(hasMultipleAppWindows(windows, "com.vpr.screenlate")).isFalse()
    }

    @Test
    fun `multiple app windows or pip on default display trigger whole-display capture`() {
        val multi = listOf(
            appWindow(pkg = "org.example.bg"),
            appWindow(width = 600, height = 900, pkg = "org.example.mini"),
        )
        assertThat(hasMultipleAppWindows(multi, "com.vpr.screenlate")).isTrue()

        val pip = listOf(
            appWindow(isInPip = true, pkg = "org.example.video"),
        )
        assertThat(hasMultipleAppWindows(pip, "com.vpr.screenlate")).isTrue()
    }

    @Test
    fun `zero-sized app windows are ignored`() {
        val emptySecond = listOf(
            appWindow(pkg = "org.example.reader"),
            appWindow(width = 0, height = 100, pkg = "org.example.ghost"),
        )
        assertThat(hasMultipleAppWindows(emptySecond, "com.vpr.screenlate")).isFalse()
    }

    private fun appWindow(
        width: Int = 1080,
        height: Int = 2400,
        isInPip: Boolean = false,
        pkg: String? = null,
    ) = AppWindowSnapshot(
        width = width,
        height = height,
        isInPip = isInPip,
        packageName = pkg,
    )
}
