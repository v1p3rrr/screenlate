package com.vpr.screenlate.overlay.ui

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.geometry.Box
import com.vpr.screenlate.core.ocr.OcrEngineType
import com.vpr.screenlate.core.ocr.OcrLine
import com.vpr.screenlate.core.ocr.OcrPage
import com.vpr.screenlate.core.ocr.OcrParagraph
import com.vpr.screenlate.core.ocr.OcrWord
import com.vpr.screenlate.core.ocr.TextLayout
import com.vpr.screenlate.overlay.source.TextFrame
import org.junit.Test

class TextSelectionModelTest {
    private fun line(text: String, box: Box, sep: String = "", vertical: Boolean = false, rtl: Boolean = false) =
        OcrLine(listOf(OcrWord(text, sep, box)), box, vertical, rtl)

    private fun model(vararg paragraphs: OcrParagraph, clip: Box? = null) =
        TextSelectionModel.from(TextLayout(OcrPage(500, 300, paragraphs.toList(), OcrEngineType.LENS)), TextFrame.Screen, clip)

    @Test
    fun `projection clamps to a short line and changes line during a diagonal sweep`() {
        val model = model(
            OcrParagraph(listOf(
                line("ab", Box(10f, 10f, 30f, 20f), " "),
                line("cdef", Box(10f, 24f, 50f, 34f)),
            )),
            OcrParagraph(listOf(line("gh", Box(10f, 50f, 30f, 60f)))),
        )
        assertThat(model.charIndexAt(150f, 15f, 8f)).isNull()
        assertThat(model.wordRangeAt(12f, 15f, 0f)).isEqualTo(SelectionRange(0, 1))
        assertThat(model.projectPointer(65f, 21f, 0)).isEqualTo(1 to 0)
        assertThat(model.projectPointer(43f, 27f, 0)).isEqualTo(5 to 1)
        assertThat(model.projectPointer(18f, 52f, 1)).isEqualTo(6 to 2)
        assertThat(model.extractText(SelectionRange(1, 6), "\n")).isEqualTo("b cdef\ng")
        assertThat(model.selectionBoxes(SelectionRange(1, 6))).hasSize(3)
    }

    @Test
    fun `side by side columns override stickiness when the pointer enters the next line`() {
        val model = model(
            OcrParagraph(listOf(line("ab", Box(0f, 10f, 20f, 20f)))),
            OcrParagraph(listOf(line("cd", Box(60f, 10f, 80f, 20f)))),
        )
        assertThat(model.projectPointer(65f, 14f, 0)).isEqualTo(2 to 1)
    }

    @Test
    fun `a sweep past the end of a much shorter line still advances to that line`() {
        val model = model(OcrParagraph(listOf(
            line("first", Box(10f, 10f, 480f, 20f), " "),
            line("end", Box(10f, 22f, 35f, 32f)),
        )))
        assertThat(model.projectPointer(400f, 25f, 0)).isEqualTo(7 to 1)
    }

    @Test
    fun `a distant vertical line does not steal projection from nearby horizontal text`() {
        val model = model(
            OcrParagraph(listOf(line("縦書", Box(400f, 0f, 420f, 120f), vertical = true))),
            OcrParagraph(listOf(line("horizontal", Box(0f, 270f, 450f, 290f)))),
        )
        assertThat(model.projectPointer(410f, 265f)?.second).isEqualTo(1)
    }

    @Test
    fun `a word tap on app text selects one word within the engine line`() {
        val model = model(OcrParagraph(listOf(line("cat dog", Box(0f, 10f, 70f, 20f)))))
        val cat = model.wordRangeAt(15f, 15f, 0f)!!
        val dog = model.wordRangeAt(55f, 15f, 0f)!!
        assertThat(model.extractText(cat)).isEqualTo("cat")
        assertThat(model.extractText(dog)).isEqualTo("dog")
        assertThat(model.extractText(SelectionRange(cat.start, dog.endInclusive))).isEqualTo("cat dog")
    }

    @Test
    fun `app text preserves explicit newlines without aiming at blank boxes`() {
        val model = model(OcrParagraph(listOf(
            line("שלום\n", Box(50f, 10f, 100f, 20f), rtl = true),
            line("\n", Box(90f, 25f, 100f, 35f), rtl = true),
            line("עולם", Box(50f, 40f, 100f, 50f), rtl = true),
        )))
        val all = SelectionRange(0, model.chars.lastIndex)
        assertThat(model.lines).hasSize(2)
        assertThat(model.chars).hasSize(8)
        assertThat(model.selectionBoxes(all)).hasSize(2)
        assertThat(model.extractText(all)).isEqualTo("שלום\n\nעולם")
        assertThat(model.previewText(all)).isEqualTo("שלום עולם")
    }

    @Test
    fun `vertical columns start on the right and handles can cross`() {
        val model = model(
            OcrParagraph(listOf(line("縦書", Box(10f, 30f, 30f, 70f), vertical = true))),
            OcrParagraph(listOf(line("日本", Box(45f, 30f, 65f, 70f), vertical = true))),
        )
        assertThat(model.extractText(SelectionRange(0, 3), " ")).isEqualTo("日本縦書")
        assertThat(model.projectPointer(25f, 58f, 0)).isEqualTo(3 to 1)
        assertThat(model.updateHandle(SelectionRange(0, 1), true, 3)).isEqualTo(SelectionRange(1, 3) to false)
        val (start, end) = model.handleAnchors(SelectionRange(0, 1), Box(0f, 0f, 200f, 200f), 20f)
        assertThat(start).isEqualTo(HandleAnchor(55f, 30f, above = true, vertical = true))
        assertThat(end).isEqualTo(HandleAnchor(55f, 70f, vertical = true))
    }

    @Test
    fun `vertical page keeps right to left order when one short paragraph is horizontal`() {
        val model = model(
            OcrParagraph(listOf(line("左柱", Box(10f, 10f, 30f, 70f), vertical = true))),
            OcrParagraph(listOf(line("右柱", Box(80f, 40f, 100f, 100f), vertical = true))),
            OcrParagraph(listOf(line("!", Box(45f, 5f, 55f, 15f), vertical = false))),
        )
        assertThat(model.extractText(SelectionRange(0, model.chars.lastIndex), " ")).isEqualTo("右柱 ! 左柱")
    }

    @Test
    fun `RTL handles use visual edges and bottom handles flip inside system bounds`() {
        val model = model(OcrParagraph(listOf(line("שלום", Box(0f, 80f, 40f, 95f), rtl = true))))
        assertThat(model.projectPointer(39f, 87f)).isEqualTo(0 to 0)
        assertThat(model.projectPointer(1f, 87f)).isEqualTo(3 to 0)
        val (start, end) = model.handleAnchors(SelectionRange(0, 3), Box(0f, 0f, 200f, 100f), 20f)
        assertThat(start).isEqualTo(HandleAnchor(40f, 80f, above = true))
        assertThat(end).isEqualTo(HandleAnchor(0f, 80f, leanLeft = true, above = true))
    }

    @Test
    fun `clips individual glyphs and keeps supplementary characters whole`() {
        val model = model(
            OcrParagraph(listOf(line("x𠮷y", Box(0f, 0f, 30f, 10f)))),
            clip = Box(10f, 0f, 30f, 10f),
        )
        assertThat(model.chars.map(SelectableChar::text)).containsExactly("𠮷", "y").inOrder()
        assertThat(model.extractText(SelectionRange(0, 1))).isEqualTo("𠮷y")
    }

    @Test
    fun `a clipped word at the end of a wrapped line keeps its separator`() {
        val model = model(
            OcrParagraph(listOf(
                line("alpha", Box(0f, 0f, 50f, 10f), " "),
                line("bet", Box(0f, 15f, 30f, 25f)),
            )),
            clip = Box(0f, 0f, 30f, 30f),
        )
        assertThat(model.extractText(SelectionRange(0, model.chars.lastIndex))).isEqualTo("alp bet")
    }
}
