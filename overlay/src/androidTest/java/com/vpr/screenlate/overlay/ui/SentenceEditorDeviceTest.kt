package com.vpr.screenlate.overlay.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.ContextParagraph
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.sentence.SentenceEditorState
import com.vpr.screenlate.overlay.sentence.SentenceOverride
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import org.junit.Test

@SdkSuppress(minSdkVersion = 30)
class SentenceEditorDeviceTest {

    private fun overlayWindowManager(
        real: WindowManager,
        onAdd: (View, WindowManager.LayoutParams) -> Unit,
    ): WindowManager = Proxy.newProxyInstance(
        WindowManager::class.java.classLoader,
        arrayOf(WindowManager::class.java),
    ) { _, method, args ->
        if (method.name == "addView") {
            val view = args!![0] as View
            val params = (args[1] as WindowManager.LayoutParams).apply {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            onAdd(view, params)
            real.addView(view, params)
            null
        } else {
            method.invoke(real, *(args ?: emptyArray()))
        }
    } as WindowManager

    @Test
    fun phase1BoundarySteppingOutsideTapIgnoreAndCommit() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Requires the test package's overlay permission", Settings.canDrawOverlays(context))
        val real = context.getSystemService(WindowManager::class.java)
        lateinit var root: View
        lateinit var addedParams: WindowManager.LayoutParams
        val manager = overlayWindowManager(real) { v, p ->
            root = v
            addedParams = p
        }

        val paragraphs = listOf(
            ContextParagraph(0, "Far before."),
            ContextParagraph(1, "Near before."),
            ContextParagraph(2, "Before one."),
            ContextParagraph(3, "Target word here."),
            ContextParagraph(4, "After one."),
            ContextParagraph(5, "Near after."),
            ContextParagraph(6, "Far after."),
        )
        val extracted = Sentence.extractWithRanges("Target word here.", 7, 4, Language.ENGLISH)
        val session = SentenceSegments.Session(paragraphs, 3, extracted, Language.ENGLISH)
        val state = SentenceEditorState(session, initialOverride = null)
        val editor = SentenceEditorOverlay(context, manager)
        var committed: SentenceEditorState.CommitResult? = null
        var dismissed = false

        try {
            withContext(Dispatchers.Main) {
                assertThat(
                    editor.show(
                        state = state,
                        primaryColor = Color.BLUE,
                        dark = false,
                        eInk = false,
                        onCommit = { committed = it },
                        onDismiss = { dismissed = true },
                    ),
                ).isTrue()
            }
            instrumentation.waitForIdleSync()
            delay(150)

            withContext(Dispatchers.Main) {
                // Edge-to-edge fitInsetsTypes(0) + subtle dim scrim.
                assertThat(addedParams.fitInsetsTypes).isEqualTo(0)
                val bg = root.background as ColorDrawable
                assertThat(Color.alpha(bg.color)).isGreaterThan(0)
                assertThat(Color.alpha(bg.color)).isLessThan(0x60)

                // Card wraps tightly around a short 1-line sentence instead of stretching to 100% height,
                // and footer Cancel/Done fit fully inside screen bounds without clipping or double-inset crushing.
                val card = (root as ViewGroup).getChildAt(0)
                val screen = real.currentWindowMetrics.bounds
                assertThat(card.height).isGreaterThan(0)
                assertThat(card.height).isLessThan((screen.height() * 0.75f).toInt())
                assertThat(card.width).isAtMost(screen.width())

                val done = root.findButtonByText(context.getString(R.string.overlay_sentence_done))
                val reset = root.findButtonByText(context.getString(R.string.overlay_sentence_reset))
                val loc = IntArray(2).also(done::getLocationOnScreen)
                assertThat(reset.width).isGreaterThan(0)
                assertThat(done.width).isGreaterThan(0)
                assertThat(done.height).isGreaterThan(0)
                assertThat(loc[1] + done.height).isAtMost(screen.bottom)
                assertThat(loc[0] + done.width).isAtMost(screen.right)
            }

            // Tapping the outside backdrop corner does NOT dismiss the editor.
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 12f, 12f, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            val up = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, 12f, 12f, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try {
                instrumentation.uiAutomation.injectInputEvent(down, true)
                instrumentation.uiAutomation.injectInputEvent(up, true)
            } finally {
                down.recycle()
                up.recycle()
            }
            instrumentation.waitForIdleSync()
            delay(100)
            withContext(Dispatchers.Main) {
                assertThat(editor.isShowing).isTrue()
                assertThat(dismissed).isFalse()

                // Expand start once, expand end once, and commit.
                root.findViewByContentDescription(context.getString(R.string.overlay_sentence_expand_start)).performClick()
                root.findViewByContentDescription(context.getString(R.string.overlay_sentence_expand_end)).performClick()
                assertThat(state.session.assemble().sentence.text).isEqualTo("Before one. Target word here. After one.")

                // Load more before reveals paragraph 0.
                assertThat(state.session.canLoadMoreBefore).isTrue()
                root.findButtonsByText(context.getString(R.string.overlay_sentence_load_more)).first().performClick()
                assertThat(state.session.loadedStartListIndex).isEqualTo(0)

                root.findButtonByText(context.getString(R.string.overlay_sentence_done)).performClick()
                assertThat(editor.isShowing).isFalse()
                assertThat(committed).isInstanceOf(SentenceEditorState.CommitResult.Apply::class.java)
                val applied = (committed as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Boundaries
                assertThat(applied.text).isEqualTo("Before one. Target word here. After one.")
            }
        } finally {
            withContext(Dispatchers.Main) { editor.dismiss(notifyDismiss = false) }
        }
    }

    @Test
    fun phase2ManualTypingRichSpanStripDirtyConfirmAndEInkRtl() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Requires the test package's overlay permission", Settings.canDrawOverlays(context))
        val real = context.getSystemService(WindowManager::class.java)
        lateinit var root: View
        lateinit var addedParams: WindowManager.LayoutParams
        val manager = overlayWindowManager(real) { v, p ->
            root = v
            addedParams = p
        }

        val arabic = "الجملة الأولى. الكلمة هنا."
        val word = "الكلمة"
        val extracted = Sentence.extractWithRanges(arabic, arabic.indexOf(word), word.length, Language.ARABIC)
        val session = SentenceSegments.Session(listOf(ContextParagraph(0, arabic)), 0, extracted, Language.ARABIC)
        val state = SentenceEditorState(session, initialOverride = null)
        val editor = SentenceEditorOverlay(context, manager)
        var committed: SentenceEditorState.CommitResult? = null

        try {
            withContext(Dispatchers.Main) {
                assertThat(
                    editor.show(
                        state = state,
                        primaryColor = Color.BLUE,
                        dark = false,
                        eInk = true,
                        onCommit = { committed = it },
                        onDismiss = {},
                    ),
                ).isTrue()
            }
            instrumentation.waitForIdleSync()
            delay(100)

            withContext(Dispatchers.Main) {
                // E-ink mode uses transparent scrim.
                val bg = root.background as ColorDrawable
                assertThat(bg.color).isEqualTo(Color.TRANSPARENT)

                // RTL arrow button enforces LTR textDirection so bidi does not flip "+ →".
                val expandStart = root.findViewByContentDescription(context.getString(R.string.overlay_sentence_expand_start))
                assertThat(expandStart.textDirection).isEqualTo(View.TEXT_DIRECTION_LTR)

                // Enter Phase 2 manual edit mode.
                root.findButtonContaining(context.getString(R.string.overlay_sentence_edit_text)).performClick()
                assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.MANUAL)
                assertThat(addedParams.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM).isEqualTo(0)

                val edit = root.findEditText()
                // Simulate rich paste -> rich spans must be stripped cleanly.
                val rich = SpannableString("نص جديد\nمع سطر ثاني").apply {
                    setSpan(ForegroundColorSpan(Color.RED), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                edit.setText(rich)
                assertThat(edit.text.getSpans(0, edit.text.length, ForegroundColorSpan::class.java)).isEmpty()
                assertThat(edit.text.getSpans(0, edit.text.length, StyleSpan::class.java)).isEmpty()

                // Missing-word notice appears while Done remains enabled.
                val done = root.findButtonByText(context.getString(R.string.overlay_sentence_done))
                assertThat(done.isEnabled).isTrue()
                assertThat(root.allTextViews().any {
                    it.visibility == View.VISIBLE &&
                        it.text.toString() == context.getString(R.string.overlay_sentence_word_missing)
                }).isTrue()

                // Tapping Cancel when dirty shows inline discard confirmation instead of immediately closing.
                root.findButtonByText(context.getString(R.string.overlay_sentence_cancel)).performClick()
                assertThat(editor.isShowing).isTrue()
                assertThat(root.allTextViews().any {
                    it.visibility == View.VISIBLE &&
                        it.text.toString() == context.getString(R.string.overlay_sentence_discard_title)
                }).isTrue()

                // Back key dismisses the inline confirmation and returns to editing.
                root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
                root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
                assertThat(editor.isShowing).isTrue()

                // Done commits collapsed single-line Manual override.
                done.performClick()
                assertThat(editor.isShowing).isFalse()
                val applied = (committed as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Manual
                assertThat(applied.text).isEqualTo("نص جديد مع سطر ثاني")
            }
        } finally {
            withContext(Dispatchers.Main) { editor.dismiss(notifyDismiss = false) }
        }
    }

    private fun View.allTextViews(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).allTextViews() }
        else -> emptyList()
    }

    private fun View.allButtons(): List<Button> = allTextViews().filterIsInstance<Button>()

    private fun View.findButtonByText(text: String): Button =
        allButtons().first { it.visibility == View.VISIBLE && it.text.toString() == text }

    private fun View.findButtonsByText(text: String): List<Button> =
        allButtons().filter { it.visibility == View.VISIBLE && it.text.toString() == text }

    private fun View.findButtonContaining(substring: String): Button =
        allButtons().first { it.visibility == View.VISIBLE && it.text.toString().contains(substring) }

    private fun View.findViewByContentDescription(desc: String): View =
        allTextViews().first { it.visibility == View.VISIBLE && it.contentDescription?.toString() == desc }

    private fun View.findEditText(): EditText = allTextViews().filterIsInstance<EditText>().first()
}
