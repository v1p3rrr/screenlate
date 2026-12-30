package com.vpr.screenlate.ui

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.vpr.screenlate.R

internal fun ComposeTestRule.verifyCredentialFieldKeyboard(label: String, credential: String) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val field = onNodeWithText(label)
    val show = onNodeWithContentDescription(context.getString(R.string.ai_api_key_show))
    val hide = onNodeWithContentDescription(context.getString(R.string.ai_api_key_hide))
    val value = AnnotatedString(credential)
    val masked = AnnotatedString("\u2022".repeat(credential.length))

    fun assertDraft(displayedValue: AnnotatedString) {
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, displayedValue))
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.InputText, value))
    }

    fun awaitFocusRelease() {
        // Platform insets may report IME dismissal before Compose applies the focus effect.
        waitUntil(timeoutMillis = 5_000) { !field.fetchSemanticsNode().config[SemanticsProperties.Focused] }
        field.assertIsNotFocused()
    }

    field.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    waitForKeyboard(visible = true)
    show.performSemanticsAction(SemanticsActions.OnClick)
    assertDraft(value)
    hide.performSemanticsAction(SemanticsActions.OnClick)
    assertDraft(masked)
    field.assertIsFocused()
    waitForKeyboard(visible = true)

    instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    waitForKeyboard(visible = false)
    awaitFocusRelease()
    assertDraft(masked)

    field.performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
    waitForKeyboard(visible = true)
    show.performSemanticsAction(SemanticsActions.OnClick)
    field.performImeAction()
    waitForKeyboard(visible = false)
    field.assertIsFocused()
    assertDraft(value)

    hide.performSemanticsAction(SemanticsActions.OnClick)
    awaitFocusRelease()
    assertDraft(masked)
}

private fun ComposeTestRule.waitForKeyboard(visible: Boolean) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    waitUntil(timeoutMillis = 5_000) {
        var keyboardVisible: Boolean? = null
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull()
            keyboardVisible = activity?.window?.decorView?.let(ViewCompat::getRootWindowInsets)
                ?.isVisible(WindowInsetsCompat.Type.ime())
        }
        keyboardVisible == visible
    }
}
