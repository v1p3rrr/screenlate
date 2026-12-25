package com.vpr.screenlate.overlay.sentence

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.core.anki.note.SentenceSegments
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrParagraph
import com.vpr.screenlate.core.ocr.OcrWord
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.core.ocr.TextPosition
import org.junit.Test

class SentenceContextBuilderTest {

    private fun para(
        text: String,
        box: Box,
        vertical: Boolean = false,
        rtl: Boolean = false,
        engine: OcrEngineType = OcrEngineType.LENS,
    ): OcrParagraph = OcrParagraph(
        lines = listOf(OcrLine(listOf(OcrWord(text, "", box, engine = engine)), box, vertical = vertical, rightToLeft = rtl)),
        engine = engine,
    )

    private fun page(paragraphs: List<OcrParagraph>, engine: OcrEngineType = OcrEngineType.LENS) =
        OcrPage(1000, 2000, paragraphs, engine)

    @Test
    fun verticalMangaOrdersRightToLeftAndSkipsBlankParagraphs() {
        val leftBubble = para("後のセリフ。", Box(100f, 100f, 140f, 300f), vertical = true)
        val blank = para("   ", Box(250f, 100f, 290f, 300f), vertical = true)
        val rightBubble = para("最初のセリフ。", Box(420f, 100f, 460f, 300f), vertical = true)
        val layout = TextLayout(page(listOf(leftBubble, blank, rightBubble), OcrEngineType.LENS))

        val context = SentenceContextBuilder.contextParagraphs(layout, targetParagraphIndex = 0)
        assertThat(context.map { it.text }).containsExactly("最初のセリフ。", "後のセリフ。").inOrder()
    }

    @Test
    fun mixedModeIsolatesAppTextNodesFromOcrParagraphs() {
        val app1 = para("App node one.", Box(0f, 0f, 300f, 40f), engine = OcrEngineType.ACCESSIBILITY)
        val ocr1 = para("Image caption.", Box(0f, 50f, 300f, 90f), engine = OcrEngineType.LENS)
        val app2 = para("App node two.", Box(0f, 100f, 300f, 140f), engine = OcrEngineType.ACCESSIBILITY)
        val ocr2 = para("Second caption.", Box(0f, 150f, 300f, 190f), engine = OcrEngineType.LENS)
        val layout = TextLayout(page(listOf(app1, ocr1, app2, ocr2), OcrEngineType.ACCESSIBILITY))

        assertThat(SentenceContextBuilder.contextParagraphs(layout, 0).map { it.text })
            .containsExactly("App node one.", "App node two.").inOrder()
        assertThat(SentenceContextBuilder.contextParagraphs(layout, 1).map { it.text })
            .containsExactly("Image caption.", "Second caption.").inOrder()
    }

    @Test
    fun overridesPersistWithinSameOriginalSentenceAndIsolateNeighborsAndLayouts() {
        val p0 = para("First sentence. Second sentence.", Box(0f, 0f, 400f, 40f))
        val p1 = para("Next block.", Box(0f, 50f, 400f, 90f))
        val layout = TextLayout(page(listOf(p0, p1), OcrEngineType.LENS))
        val overrides = SentenceOverrides()

        // Aim at "First" in p0, expand across both sentences and p1.
        val firstEff = SentenceContextBuilder.resolveEffective(
            scanId = 1, layoutId = 10L, layout = layout,
            position = TextPosition(0, 0), matchedCodePoints = 5,
            language = Language.ENGLISH, variantMatched = null, overrides = overrides,
        )
        assertThat(firstEff.sentence).isEqualTo(Sentence("", "First", " sentence."))

        val context = SentenceContextBuilder.contextParagraphs(layout, 0)
        val session = SentenceSegments.Session(context, 0, firstEff.extracted, Language.ENGLISH)
        session.expandEnd() // Second sentence.
        session.expandEnd() // Next block.
        val assembled = session.assemble()
        assertThat(overrides.put(firstEff.key, SentenceOverride.Boundaries(assembled.span, assembled.sentence.text))).isTrue()
        val revAfterPut = overrides.revision
        // Repeating the identical save is a no-op.
        assertThat(overrides.put(firstEff.key, SentenceOverride.Boundaries(assembled.span, assembled.sentence.text))).isFalse()
        assertThat(overrides.revision).isEqualTo(revAfterPut)

        // Aim at "sentence" inside the SAME original sentence ("First sentence.") -> keeps override & updates cloze.
        val secondWordInSame = SentenceContextBuilder.resolveEffective(
            scanId = 1, layoutId = 10L, layout = layout,
            position = TextPosition(0, 6), matchedCodePoints = 8,
            language = Language.ENGLISH, variantMatched = null, overrides = overrides,
        )
        assertThat(secondWordInSame.isModified).isTrue()
        assertThat(secondWordInSame.sentence).isEqualTo(Sentence("First ", "sentence", ". Second sentence. Next block."))

        // Aim at "Next" in expanded neighbor p1 -> opens p1's own original sentence!
        val neighborWord = SentenceContextBuilder.resolveEffective(
            scanId = 1, layoutId = 10L, layout = layout,
            position = TextPosition(1, 0), matchedCodePoints = 4,
            language = Language.ENGLISH, variantMatched = null, overrides = overrides,
        )
        assertThat(neighborWord.isModified).isFalse()
        assertThat(neighborWord.sentence).isEqualTo(Sentence("", "Next", " block."))

        // Same coordinates in a different layoutId (e.g., final OCR replacing draft) never collide.
        val differentLayout = SentenceContextBuilder.resolveEffective(
            scanId = 1, layoutId = 11L, layout = layout,
            position = TextPosition(0, 0), matchedCodePoints = 5,
            language = Language.ENGLISH, variantMatched = null, overrides = overrides,
        )
        assertThat(differentLayout.isModified).isFalse()

        // Removing restores auto-extracted sentence.
        assertThat(overrides.remove(firstEff.key)).isTrue()
        val afterReset = SentenceContextBuilder.resolveEffective(
            scanId = 1, layoutId = 10L, layout = layout,
            position = TextPosition(0, 0), matchedCodePoints = 5,
            language = Language.ENGLISH, variantMatched = null, overrides = overrides,
        )
        assertThat(afterReset.isModified).isFalse()
        assertThat(afterReset.sentence).isEqualTo(Sentence("", "First", " sentence."))
    }
}
