package com.vpr.screenlate.overlay.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.ContextParagraph
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.overlay.R
import com.vpr.screenlate.overlay.sentence.SentenceEditorState
import com.vpr.screenlate.overlay.sentence.SentenceOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Test

class SentenceEditorDeviceTest {

    private suspend fun awaitActivity(monitor: android.app.Instrumentation.ActivityMonitor): SentenceEditorActivity {
        val activity = withContext(Dispatchers.IO) { monitor.waitForActivityWithTimeout(5_000) }
        assertThat(activity).isInstanceOf(SentenceEditorActivity::class.java)
        return activity as SentenceEditorActivity
    }

    @Test
    fun boundariesAutoLoadOutsideTapCloseAndCommitInRealActivity() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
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

        // 1. Clean outside tap closes immediately without confirmation (even from Text tab).
        run {
            val monitor = instrumentation.addMonitor(SentenceEditorActivity::class.java.name, null, false)
            val state = SentenceEditorState(SentenceSegments.Session(paragraphs, 3, extracted, Language.ENGLISH), null)
            var dismissed = false
            try {
                withContext(Dispatchers.Main) {
                    assertThat(
                        SentenceEditorCoordinator.launch(
                            context = context,
                            state = state,
                            primaryColor = Color.BLUE,
                            dark = false,
                            eInk = false,
                            onCommit = {},
                            onDismiss = { _ -> dismissed = true },
                        ),
                    ).isTrue()
                }
                val activity = awaitActivity(monitor)
                instrumentation.waitForIdleSync()
                delay(120)

                withContext(Dispatchers.Main) {
                    val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as SentenceEditorView
                    val bg = root.background as ColorDrawable
                    assertThat(Color.alpha(bg.color)).isGreaterThan(0)
                    assertThat(Color.alpha(bg.color)).isLessThan(0x60)

                    // Segmented Boundaries | Text tabs must be genuinely laid out (not collapsed to 0px).
                    val minTabH = (36 * context.resources.displayMetrics.density).toInt()
                    val boundariesTab = root.findButtonContaining(context.getString(R.string.overlay_sentence_tab_boundaries))
                    val textTab = root.findButtonContaining(context.getString(R.string.overlay_sentence_tab_text))
                    assertThat(boundariesTab.visibility).isEqualTo(View.VISIBLE)
                    assertThat(textTab.visibility).isEqualTo(View.VISIBLE)
                    assertThat(boundariesTab.width).isGreaterThan(0)
                    assertThat(textTab.width).isGreaterThan(0)
                    assertThat(boundariesTab.height).isAtLeast(minTabH)
                    assertThat(textTab.height).isEqualTo(boundariesTab.height)
                    assertThat((boundariesTab.parent as View).height).isAtLeast(minTabH)

                    // Switch to Text tab without making changes; outside tap must still close immediately.
                    textTab.performClick()
                    assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.MANUAL)
                    assertThat(state.isDirty).isFalse()

                    val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 4f, 4f, 0)
                    val up = MotionEvent.obtain(0, 10, MotionEvent.ACTION_UP, 4f, 4f, 0)
                    try {
                        root.dispatchTouchEvent(down)
                        root.dispatchTouchEvent(up)
                    } finally {
                        down.recycle()
                        up.recycle()
                    }
                }
                instrumentation.waitForIdleSync()
                delay(150)
                assertThat(dismissed).isTrue()
                assertThat(SentenceEditorCoordinator.isShowing).isFalse()
            } finally {
                instrumentation.removeMonitor(monitor)
                withContext(Dispatchers.Main) { SentenceEditorCoordinator.dismiss(notifyDismiss = false) }
            }
        }

        // 2. Boundary stepping auto-loads beyond ±2, renders without inline ↵, confirms dirty outside tap, and commits.
        run {
            val monitor = instrumentation.addMonitor(SentenceEditorActivity::class.java.name, null, false)
            val state = SentenceEditorState(SentenceSegments.Session(paragraphs, 3, extracted, Language.ENGLISH), null)
            var committed: SentenceEditorState.CommitResult? = null
            try {
                withContext(Dispatchers.Main) {
                    assertThat(
                        SentenceEditorCoordinator.launch(
                            context = context,
                            state = state,
                            primaryColor = Color.BLUE,
                            dark = true,
                            eInk = false,
                            onCommit = { committed = it },
                            onDismiss = { _ -> },
                        ),
                    ).isTrue()
                }
                val activity = awaitActivity(monitor)
                instrumentation.waitForIdleSync()
                delay(120)

                withContext(Dispatchers.Main) {
                    val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as SentenceEditorView
                    val minTabH = (36 * context.resources.displayMetrics.density).toInt()
                    val boundariesTab = root.findButtonContaining(context.getString(R.string.overlay_sentence_tab_boundaries))
                    val textTab = root.findButtonContaining(context.getString(R.string.overlay_sentence_tab_text))
                    assertThat(boundariesTab.height).isAtLeast(minTabH)
                    assertThat(textTab.height).isEqualTo(boundariesTab.height)
                    val previewText = root.findAllViews<TextView>().first { it.text.toString().contains("Target word here.") }
                    // Clean newline separation instead of inline ↵ clutter.
                    assertThat(previewText.text.toString()).doesNotContain("↵")
                    assertThat(previewText.text.toString()).contains("\n")

                    // Expand start 3 times -> auto-loads paragraph 0 without needing a "Load more" button.
                    val expandStart = root.findViewByContentDescription(context.getString(R.string.overlay_sentence_expand_start))
                    expandStart.performClick()
                    expandStart.performClick()
                    expandStart.performClick()
                    assertThat(state.session.loadedStartListIndex).isEqualTo(0)
                    assertThat(state.session.assemble().sentence.text).startsWith("Far before.")

                    // Dirty outside tap opens confirmation instead of silently closing.
                    val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 4f, 4f, 0)
                    val up = MotionEvent.obtain(0, 10, MotionEvent.ACTION_UP, 4f, 4f, 0)
                    try {
                        root.dispatchTouchEvent(down)
                        root.dispatchTouchEvent(up)
                    } finally {
                        down.recycle()
                        up.recycle()
                    }
                    assertThat(SentenceEditorCoordinator.isShowing).isTrue()
                    root.findButtonByText(context.getString(R.string.audio_editor_keep_editing)).performClick()

                    // Commit updated boundaries.
                    root.findButtonByText(context.getString(R.string.overlay_sentence_done)).performClick()
                }
                instrumentation.waitForIdleSync()
                delay(150)
                assertThat(SentenceEditorCoordinator.isShowing).isFalse()
                assertThat(committed).isInstanceOf(SentenceEditorState.CommitResult.Apply::class.java)
                val applied = (committed as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Boundaries
                assertThat(applied.text).isEqualTo("Far before. Near before. Before one. Target word here.")
            } finally {
                instrumentation.removeMonitor(monitor)
                withContext(Dispatchers.Main) { SentenceEditorCoordinator.dismiss(notifyDismiss = false) }
            }
        }
    }

    @Test
    fun textTabRichSpanStripResetConfirmationAndEInkRtl() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val paragraphs = listOf(ContextParagraph(0, "مرحبا بالعالم"))
        val extracted = Sentence.extractWithRanges("مرحبا بالعالم", 0, 5, Language.ARABIC)
        val state = SentenceEditorState(SentenceSegments.Session(paragraphs, 0, extracted, Language.ARABIC), null)
        val monitor = instrumentation.addMonitor(SentenceEditorActivity::class.java.name, null, false)
        var committed: SentenceEditorState.CommitResult? = null
        try {
            withContext(Dispatchers.Main) {
                assertThat(
                    SentenceEditorCoordinator.launch(
                        context = context,
                        state = state,
                        primaryColor = Color.BLUE,
                        dark = false,
                        eInk = true,
                        onCommit = { committed = it },
                        onDismiss = { _ -> },
                    ),
                ).isTrue()
            }
            val activity = awaitActivity(monitor)
            instrumentation.waitForIdleSync()
            delay(120)

            withContext(Dispatchers.Main) {
                val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as SentenceEditorView
                val bg = root.background as ColorDrawable
                assertThat(bg.color).isEqualTo(Color.TRANSPARENT)

                // Switch to Text tab, paste styled spans, and verify spans are stripped.
                root.findButtonContaining(context.getString(R.string.overlay_sentence_tab_text)).performClick()
                val editText = root.findAllViews<EditText>().single()
                assertThat(editText.isVerticalScrollBarEnabled).isTrue()
                assertThat(editText.textDirection).isEqualTo(View.TEXT_DIRECTION_RTL)

                val rich = SpannableString("نص جديد\nالسطر الثاني").apply {
                    setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(Color.RED), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                editText.setText(rich)
                assertThat(editText.text.getSpans(0, editText.text.length, ForegroundColorSpan::class.java)).isEmpty()
                assertThat(editText.text.getSpans(0, editText.text.length, StyleSpan::class.java)).isEmpty()

                // Missing looked-up word shows inline notice.
                val missingVisible = root.findAllViews<TextView>().any {
                    it.visibility == View.VISIBLE && it.text == context.getString(R.string.overlay_sentence_word_missing)
                }
                assertThat(missingVisible).isTrue()

                // Header Reset with manual edits asks confirmation before wiping text.
                root.findViewByContentDescription(context.getString(R.string.overlay_sentence_reset)).performClick()
                assertThat(root.findButtonByText(context.getString(R.string.audio_editor_keep_editing)).visibility)
                    .isEqualTo(View.VISIBLE)
                root.findButtonByText(context.getString(R.string.audio_editor_keep_editing)).performClick()
                assertThat(state.phase).isEqualTo(SentenceEditorState.Phase.MANUAL)

                // Commit collapses multiline into single line.
                root.findButtonByText(context.getString(R.string.overlay_sentence_done)).performClick()
            }
            instrumentation.waitForIdleSync()
            delay(150)
            assertThat(committed).isInstanceOf(SentenceEditorState.CommitResult.Apply::class.java)
            val applied = (committed as SentenceEditorState.CommitResult.Apply).override as SentenceOverride.Manual
            assertThat(applied.text).isEqualTo("نص جديد السطر الثاني")
        } finally {
            instrumentation.removeMonitor(monitor)
            withContext(Dispatchers.Main) { SentenceEditorCoordinator.dismiss(notifyDismiss = false) }
        }
    }

    private inline fun <reified T : View> View.findAllViews(): List<T> {
        val out = mutableListOf<T>()
        val queue = ArrayDeque<View>()
        queue.addLast(this)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v is T) out += v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) queue.addLast(v.getChildAt(i))
            }
        }
        return out
    }

    private fun View.findButtonByText(label: String): Button =
        findAllViews<Button>().first { it.text.toString() == label }

    private fun View.findButtonContaining(label: String): Button =
        findAllViews<Button>().first { it.text.toString().contains(label) }

    private fun View.findViewByContentDescription(desc: String): View =
        findAllViews<View>().first { it.contentDescription?.toString() == desc }
}
