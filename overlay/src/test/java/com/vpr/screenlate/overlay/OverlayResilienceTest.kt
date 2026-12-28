package com.vpr.screenlate.overlay

import android.os.Build
import android.view.accessibility.AccessibilityEvent
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.photos.LookupSources
import com.vpr.screenlate.overlay.settings.SmallTextMode
import com.vpr.screenlate.overlay.source.SourceChange
import com.vpr.screenlate.overlay.source.recognition
import com.vpr.screenlate.overlay.source.sourceChange
import com.vpr.screenlate.overlay.source.viewport
import com.vpr.screenlate.overlay.ui.dispatchSelectionAction
import org.junit.Test

class OverlayResilienceTest {

    @Test
    fun `failed OCR scan does not trigger SmallTextMode ALWAYS band refinement`() {
        assertThat(shouldRefineAllBands(scanFailed = true, hasRecognizedPage = false, mode = SmallTextMode.ALWAYS)).isFalse()
        assertThat(shouldRefineAllBands(scanFailed = true, hasRecognizedPage = true, mode = SmallTextMode.ALWAYS)).isFalse()
        assertThat(shouldRefineAllBands(scanFailed = false, hasRecognizedPage = false, mode = SmallTextMode.ALWAYS)).isFalse()
        assertThat(shouldRefineAllBands(scanFailed = false, hasRecognizedPage = true, mode = SmallTextMode.OFF)).isFalse()
        assertThat(shouldRefineAllBands(scanFailed = false, hasRecognizedPage = true, mode = SmallTextMode.ON_DEMAND)).isFalse()
        assertThat(shouldRefineAllBands(scanFailed = false, hasRecognizedPage = true, mode = SmallTextMode.ALWAYS)).isTrue()
    }

    @Test
    fun `text selection share action dismisses overlay before invoking onShare`() {
        val events = mutableListOf<String>()
        dispatchSelectionAction(
            text = "hello",
            dismiss = { events += "dismiss" },
            action = { events += "share:$it" },
        )
        assertThat(events).containsExactly("dismiss", "share:hello").inOrder()

        events.clear()
        dispatchSelectionAction(
            text = "",
            dismiss = { events += "dismiss" },
            action = { events += "share:$it" },
        )
        assertThat(events).isEmpty()
    }

    @Test
    fun `reconciling photo to screen transition after deferred capture yields DOCK`() {
        val sources = LookupSources()
        val camera = sources.present()
        camera.showPhoto(1, 1, recognition(Language.JAPANESE), viewport())
        val photo = sources.source.value
        camera.close()
        val screen = sources.source.value

        assertThat(sourceChange(photo, screen)).isEqualTo(SourceChange.DOCK)
    }

    @Test
    fun `bounds-only windows changes are filtered from structural auto-pause checks on API 28+`() {
        assertThat(isStructuralWindowsChange(Build.VERSION_CODES.P, AccessibilityEvent.WINDOWS_CHANGE_BOUNDS))
            .isFalse()
        assertThat(
            isStructuralWindowsChange(
                Build.VERSION_CODES.P,
                AccessibilityEvent.WINDOWS_CHANGE_BOUNDS or AccessibilityEvent.WINDOWS_CHANGE_TITLE,
            ),
        ).isFalse()
        assertThat(
            isStructuralWindowsChange(Build.VERSION_CODES.P, AccessibilityEvent.WINDOWS_CHANGE_ACCESSIBILITY_FOCUSED),
        ).isFalse()
        assertThat(isStructuralWindowsChange(Build.VERSION_CODES.P, AccessibilityEvent.WINDOWS_CHANGE_ADDED))
            .isTrue()
        assertThat(
            isStructuralWindowsChange(
                Build.VERSION_CODES.P,
                AccessibilityEvent.WINDOWS_CHANGE_BOUNDS or AccessibilityEvent.WINDOWS_CHANGE_REMOVED,
            ),
        ).isTrue()
        assertThat(isStructuralWindowsChange(Build.VERSION_CODES.P, AccessibilityEvent.WINDOWS_CHANGE_PIP))
            .isTrue()
        assertThat(isStructuralWindowsChange(Build.VERSION_CODES.O_MR1, AccessibilityEvent.WINDOWS_CHANGE_BOUNDS))
            .isTrue()
        assertThat(isStructuralWindowsChange(Build.VERSION_CODES.P, 0))
            .isTrue()
    }
}
