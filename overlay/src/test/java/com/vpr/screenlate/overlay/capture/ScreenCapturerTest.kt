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

    @Test
    fun `single fullscreen app has no overlapping modal or lower window`() {
        val full = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 1260, bottom = 2772, isActive = true)
        assertThat(hasOverlappingModalOrLowerWindow(full, listOf(full))).isFalse()
    }

    @Test
    fun `split-screen non-overlapping windows have no overlapping modal or lower window`() {
        val top = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 1260, bottom = 1386)
        val bottom = boundsWindow(id = 2, layer = 2, left = 0, top = 1386, right = 1260, bottom = 2772)
        assertThat(hasOverlappingModalOrLowerWindow(top, listOf(top, bottom))).isFalse()
        assertThat(hasOverlappingModalOrLowerWindow(bottom, listOf(top, bottom))).isFalse()
    }

    @Test
    fun `pip over fullscreen app only triggers display capture when targeting pip`() {
        val main = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 1260, bottom = 2772)
        val pip = boundsWindow(id = 2, layer = 3, left = 760, top = 1800, right = 1220, bottom = 2100, isInPip = true)
        assertThat(hasOverlappingModalOrLowerWindow(main, listOf(main, pip))).isFalse()
        assertThat(hasOverlappingModalOrLowerWindow(pip, listOf(main, pip))).isTrue()
    }

    @Test
    fun `floating dialog overlapping lower activity triggers display capture from both dialog and edge pull-out`() {
        val activity = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 1260, bottom = 2772)
        val dialog = boundsWindow(id = 2, layer = 2, left = 108, top = 821, right = 1152, bottom = 1951, isActive = true)
        // Tapping directly on the dialog targets the dialog (higher layer).
        assertThat(pickAppWindow(listOf(activity, dialog), 500, 1200)).isEqualTo(dialog)
        assertThat(hasOverlappingModalOrLowerWindow(dialog, listOf(activity, dialog))).isTrue()
        // Pulling out from the right dock edge targets the activity beneath the dialog (lower layer).
        assertThat(pickAppWindow(listOf(activity, dialog), 1220, 1200)).isEqualTo(activity)
        assertThat(hasOverlappingModalOrLowerWindow(activity, listOf(activity, dialog))).isTrue()
    }

    @Test
    fun `zero-sized windows do not trigger overlapping display capture`() {
        val main = boundsWindow(id = 1, layer = 2, left = 0, top = 0, right = 1260, bottom = 2772, isActive = true)
        val ghostLower = boundsWindow(id = 2, layer = 1, left = 0, top = 0, right = 0, bottom = 2772)
        val ghostUpper = boundsWindow(id = 3, layer = 3, left = 100, top = 100, right = 100, bottom = 500)
        assertThat(hasOverlappingModalOrLowerWindow(main, listOf(main, ghostLower, ghostUpper))).isFalse()
    }

    @Test
    fun `same-layer overlapping non-pip window triggers display capture while same-layer pip does not`() {
        val main = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 1260, bottom = 2772)
        val dialog = boundsWindow(id = 2, layer = 1, left = 108, top = 821, right = 1152, bottom = 1951)
        val pip = boundsWindow(id = 3, layer = 1, left = 760, top = 1800, right = 1220, bottom = 2100, isInPip = true)
        assertThat(hasOverlappingModalOrLowerWindow(main, listOf(main, dialog))).isTrue()
        assertThat(hasOverlappingModalOrLowerWindow(main, listOf(main, pip))).isFalse()
    }

    @Test
    fun `pickAppWindow ignores zero-sized active window fallback`() {
        val emptyActive = boundsWindow(id = 1, layer = 1, left = 0, top = 0, right = 0, bottom = 0, isActive = true)
        assertThat(pickAppWindow(listOf(emptyActive), 500, 500)).isNull()
    }

    @Test
    fun `matchesWindowBounds detects shadow surfaceInsets size mismatch`() {
        assertThat(matchesWindowBounds(bitmapWidth = 1248, bitmapHeight = 1334, boundsWidth = 1044, boundsHeight = 1130))
            .isFalse()
        assertThat(matchesWindowBounds(bitmapWidth = 1044, bitmapHeight = 1130, boundsWidth = 1044, boundsHeight = 1130))
            .isTrue()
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

    private fun boundsWindow(
        id: Int,
        layer: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        isActive: Boolean = false,
        isInPip: Boolean = false,
    ) = WindowBoundsSnapshot(
        id = id,
        layer = layer,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        isActive = isActive,
        isInPip = isInPip,
    )
}
