package com.vpr.screenlate.overlay.capture

import android.accessibilityservice.AccessibilityService
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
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
    fun `single fullscreen app with own overlay and system bars stays on window capture`() {
        val windows = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.reader"),
            window(type = AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, pkg = "com.vpr.screenlate"),
            window(type = AccessibilityWindowInfo.TYPE_SYSTEM, pkg = "com.android.systemui", bottom = 120),
            window(type = AccessibilityWindowInfo.TYPE_INPUT_METHOD, pkg = "com.google.android.inputmethod.latin"),
        )
        assertThat(detectMultiWindowCaptureReason(windows, "com.vpr.screenlate")).isNull()
    }

    @Test
    fun `multiple app windows or pip trigger display capture`() {
        val multi = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.bg"),
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.mini", right = 600, bottom = 900),
        )
        assertThat(detectMultiWindowCaptureReason(multi, "com.vpr.screenlate")).isEqualTo("multi_app(2)")

        val pip = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.video", isInPip = true),
        )
        assertThat(detectMultiWindowCaptureReason(pip, "com.vpr.screenlate")).isEqualTo("pip")
    }

    @Test
    fun `secondary display or floating oem popup triggers display capture while thin edge handle does not`() {
        val thinHandle = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.app"),
            window(type = AccessibilityWindowInfo.TYPE_SYSTEM, pkg = "com.vivo.sidebar", right = 36, bottom = 300),
        )
        assertThat(detectMultiWindowCaptureReason(thinHandle, "com.vpr.screenlate")).isNull()

        val workbench = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.app"),
            window(type = AccessibilityWindowInfo.TYPE_SYSTEM, pkg = "com.vivo.smartmultiwindow", right = 700, bottom = 900),
        )
        assertThat(detectMultiWindowCaptureReason(workbench, "com.vpr.screenlate")).isEqualTo("floating_SYS")

        val secondary = listOf(
            window(type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.app"),
            window(displayId = 2, type = AccessibilityWindowInfo.TYPE_APPLICATION, pkg = "org.example.mini"),
        )
        assertThat(detectMultiWindowCaptureReason(secondary, "com.vpr.screenlate")).isEqualTo("other_display(2)")
    }

    @Test
    fun `window snapshot log format includes geometry and omits text`() {
        val formatted = window(
            displayId = 0,
            id = 7,
            type = AccessibilityWindowInfo.TYPE_APPLICATION,
            layer = 3,
            right = 800,
            bottom = 1200,
            isActive = true,
            isInPip = true,
            pkg = "com.example.player",
        ).formatForLog()
        assertThat(formatted).isEqualTo("d0:id=7 type=APP layer=3 [0,0-800,1200] active pip pkg=com.example.player")
    }

    private fun window(
        displayId: Int = Display.DEFAULT_DISPLAY,
        id: Int = 1,
        type: Int,
        layer: Int = 0,
        left: Int = 0,
        top: Int = 0,
        right: Int = 1080,
        bottom: Int = 2400,
        isActive: Boolean = false,
        isFocused: Boolean = false,
        isInPip: Boolean = false,
        pkg: String? = null,
    ) = WindowSnapshot(
        displayId = displayId,
        id = id,
        type = type,
        layer = layer,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        isActive = isActive,
        isFocused = isFocused,
        isInPip = isInPip,
        packageName = pkg,
    )
}
