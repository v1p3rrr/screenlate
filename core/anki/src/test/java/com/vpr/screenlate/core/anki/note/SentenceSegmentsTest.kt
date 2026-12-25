package com.vpr.screenlate.core.anki.note

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import org.junit.Test

class SentenceSegmentsTest {

    private fun sessionFor(
        paragraphs: List<String>,
        targetIndex: Int,
        word: String,
        language: Language,
        variantMatched: String? = null,
        initialSpan: SourceSpan? = null,
    ): SentenceSegments.Session {
        val targetText = paragraphs[targetIndex]
        val start = targetText.indexOf(word)
        require(start >= 0) { "Word '$word' not found in '$targetText'" }
        val extracted = Sentence.extractWithRanges(targetText, start, word.length, language, variantMatched)
        val context = paragraphs.mapIndexed { idx, text -> ContextParagraph(idx, text) }
        return SentenceSegments.Session(context, targetIndex, extracted, language, variantMatched, initialSpan)
    }

    @Test
    fun defaultSelectionMatchesSentenceExtractAcrossLanguagesAndEdgeCases() {
        data class Case(val lang: Language, val paragraph: String, val word: String, val variant: String? = null)
        val cases = listOf(
            Case(Language.ENGLISH, "She left. Mr. Smith met her at 3.14 p.m.?! Then they left.", "Smith"),
            Case(Language.RUSSIAN, "Шёл дождь. В 1999 г. он сказал: «Я приду. Обязательно» и т.д. Потом ушёл.", "сказал"),
            Case(Language.JAPANESE, "昨日は雨だった。今日は、晴れている！明日は？", "晴れ"),
            Case(Language.CHINESE, "昨天天气不好。今天很好，我们去散步吧！明天见。", "散步"),
            Case(Language.THAI, "วันนี้อากาศดีมาก\u00A0ไปเดินเล่นกันไหม พรุ่งนี้ไปไหน", "เดิน"),
            Case(Language.KHMER, "ខ្ញុំទៅ សាលារៀន។ គាត់ធ្វើការនៅភ្នំពេញ។", "សាលា"),
            Case(Language.ARABIC, "هل قرأت الكتاب؟ نعم، قرأته في المكتبة؛ كان جميلا.", "المكتبة"),
            Case(Language.RUSSIAN, "Они закон- чили работу.", "закон- чили", "закончили"),
            Case(Language.GERMAN, "Das ist gut. Er sagte “ja” und ging. Dann kam sie.", "ging"),
        )
        for (case in cases) {
            val start = case.paragraph.indexOf(case.word)
            val expected = Sentence.extract(case.paragraph, start, case.word.length, case.lang, case.variant)
            val session = sessionFor(listOf(case.paragraph), 0, case.word, case.lang, case.variant)
            val assembled = session.assemble()
            assertThat(assembled.sentence).isEqualTo(expected)
            assertThat(assembled.wordFound).isTrue()
            assertThat(assembled.wordStartOffset).isEqualTo(expected.prefix.length)
            assertThat(session.isAtDefault).isTrue()
        }
    }

    @Test
    fun thaiExpandsAcrossSpacesAndNonBreakingSpacesPreservingExactSeparators() {
        val para = "วันนี้อากาศดีมาก\u00A0ไปเดินเล่นกันไหม พรุ่งนี้ไปไหน"
        val session = sessionFor(listOf(para), 0, "เดิน", Language.THAI)
        assertThat(session.assemble().sentence.text).isEqualTo("ไปเดินเล่นกันไหม")
        assertThat(session.canExpandStart).isTrue()
        assertThat(session.canExpandEnd).isTrue()
        assertThat(session.canShrinkStart).isFalse()
        assertThat(session.canShrinkEnd).isFalse()

        assertThat(session.expandStart()).isTrue()
        assertThat(session.assemble().sentence.text).isEqualTo("วันนี้อากาศดีมาก\u00A0ไปเดินเล่นกันไหม")
        assertThat(session.assemble().sentence.body).isEqualTo("เดิน")

        assertThat(session.expandEnd()).isTrue()
        assertThat(session.assemble().sentence.text).isEqualTo(para)

        // Shrinking back restores the default exactly.
        assertThat(session.shrinkStart()).isTrue()
        assertThat(session.shrinkEnd()).isTrue()
        assertThat(session.isAtDefault).isTrue()
        assertThat(session.assemble().sentence.text).isEqualTo("ไปเดินเล่นกันไหม")
    }

    @Test
    fun thaiAndKhmerJoinAdjacentParagraphsWithSpaceWhileCjkJoinsWithoutSpace() {
        val thaiSession = sessionFor(listOf("วันนี้อากาศดีมาก", "ไปเดินเล่นกันไหม"), 1, "เดิน", Language.THAI)
        assertThat(thaiSession.expandStart()).isTrue()
        assertThat(thaiSession.assemble().sentence.text).isEqualTo("วันนี้อากาศดีมาก ไปเดินเล่นกันไหม")

        val khmerSession = sessionFor(listOf("ខ្ញុំទៅសាលារៀន។", "គាត់ធ្វើការនៅភ្នំពេញ។"), 1, "ធ្វើការ", Language.KHMER)
        assertThat(khmerSession.expandStart()).isTrue()
        assertThat(khmerSession.assemble().sentence.text).isEqualTo("ខ្ញុំទៅសាលារៀន។ គាត់ធ្វើការនៅភ្នំពេញ។")

        val jaSession = sessionFor(listOf("昨日は雨だった。", "今日は晴れている！"), 1, "晴れ", Language.JAPANESE)
        assertThat(jaSession.expandStart()).isTrue()
        assertThat(jaSession.assemble().sentence.text).isEqualTo("昨日は雨だった。今日は晴れている！")

        // CJK joins with space only when ASCII alphanumeric meets ASCII alphanumeric.
        assertThat(SentenceSegments.joinParagraphs("Hello", "World", Language.JAPANESE)).isEqualTo("Hello World")
        assertThat(SentenceSegments.joinParagraphs("東京", "大阪", Language.JAPANESE)).isEqualTo("東京大阪")
    }

    @Test
    fun japaneseSoftCommaSteppingProtectsMatchedWordCrossingSoftBreakAndNonBmpPrefix() {
        // Non-BMP emoji + CJK soft comma inside matched phrase.
        val para = "😀朝、起きたら、今日は晴れた。"
        val session = sessionFor(listOf(para), 0, "起きたら、今日", Language.JAPANESE)
        assertThat(session.assemble().sentence).isEqualTo(Sentence("😀朝、", "起きたら、今日", "は晴れた。"))
        assertThat(session.canShrinkStart).isTrue()
        assertThat(session.shrinkStart()).isTrue()
        // Cannot shrink past the segment containing the protected match.
        assertThat(session.canShrinkStart).isFalse()
        assertThat(session.assemble().sentence).isEqualTo(Sentence("", "起きたら、今日", "は晴れた。"))
    }

    @Test
    fun repairedHyphenationSurvivesBoundaryExpansionWithExactClozeOffsets() {
        val session = sessionFor(
            paragraphs = listOf("Вчера был дождь.", "Они закон- чили работу.", "Потом ушли."),
            targetIndex = 1,
            word = "закон- чили",
            language = Language.RUSSIAN,
            variantMatched = "закончили",
        )
        assertThat(session.assemble().sentence).isEqualTo(Sentence("Они ", "закончили", " работу."))
        assertThat(session.expandStart()).isTrue()
        assertThat(session.expandEnd()).isTrue()
        val assembled = session.assemble()
        assertThat(assembled.sentence).isEqualTo(Sentence("Вчера был дождь. Они ", "закончили", " работу. Потом ушли."))
        assertThat(assembled.wordStartOffset).isEqualTo("Вчера был дождь. Они ".length)
    }

    @Test
    fun loadMoreBeforeAndAfterPreservesStableSourceSpanAndReopensCleanly() {
        val paragraphs = (0..7).map { "Sentence $it." }
        val session = sessionFor(paragraphs, targetIndex = 4, word = "Sentence", language = Language.ENGLISH)
        // Initial radius ±2 covers indices 2..6.
        assertThat(session.loadedStartListIndex).isEqualTo(2)
        assertThat(session.loadedEndListIndex).isEqualTo(6)
        assertThat(session.canLoadMoreBefore).isTrue()
        assertThat(session.canLoadMoreAfter).isTrue()

        // Expand to 3..5 then load more before twice and after once.
        assertThat(session.expandStart()).isTrue()
        assertThat(session.expandEnd()).isTrue()
        val savedBeforeLoad = session.currentSpan
        assertThat(session.assemble().sentence.text).isEqualTo("Sentence 3. Sentence 4. Sentence 5.")

        assertThat(session.loadMoreBefore()).isTrue()
        assertThat(session.loadMoreBefore()).isTrue()
        assertThat(session.loadMoreAfter()).isTrue()
        assertThat(session.loadedStartListIndex).isEqualTo(0)
        assertThat(session.loadedEndListIndex).isEqualTo(7)
        assertThat(session.currentSpan).isEqualTo(savedBeforeLoad)
        assertThat(session.assemble().sentence.text).isEqualTo("Sentence 3. Sentence 4. Sentence 5.")

        // Expand all the way to 0..7 and reopen from saved SourceSpan.
        while (session.expandStart()) { /* expand to start */ }
        while (session.expandEnd()) { /* expand to end */ }
        val fullSpan = session.currentSpan
        val reopened = sessionFor(paragraphs, targetIndex = 4, word = "Sentence", language = Language.ENGLISH, initialSpan = fullSpan)
        assertThat(reopened.loadedStartListIndex).isEqualTo(0)
        assertThat(reopened.loadedEndListIndex).isEqualTo(7)
        assertThat(reopened.currentSpan).isEqualTo(fullSpan)
        assertThat(reopened.assemble().sentence.text).isEqualTo(paragraphs.joinToString(" "))
    }

    @Test
    fun manualClozeRematchWholeWordTieBreakAndMissingWord() {
        // Whole-word guard in spaced scripts: "in" must not match inside "windows".
        val insideWord = SentenceSegments.resolveManualSentence("The windows broke.", "in", 4, Language.ENGLISH)
        assertThat(insideWord.wordFound).isFalse()
        assertThat(insideWord.wordStartOffset).isNull()
        assertThat(insideWord.sentence).isEqualTo(Sentence("", "", "The windows broke."))

        // Whole-word match succeeds when standing alone.
        val standalone = SentenceSegments.resolveManualSentence("Look in the windows.", "in", 0, Language.ENGLISH)
        assertThat(standalone.wordFound).isTrue()
        assertThat(standalone.sentence).isEqualTo(Sentence("Look ", "in", " the windows."))

        // Tie-break at equal distance chooses the earlier occurrence.
        // "cat ... cat": indices 0 and 8, expectedOffset = 4 -> equal distance 4 -> chooses 0.
        val tie = SentenceSegments.resolveManualSentence("cat and cat", "cat", 4, Language.ENGLISH)
        assertThat(tie.wordFound).isTrue()
        assertThat(tie.wordStartOffset).isEqualTo(0)
        assertThat(tie.sentence).isEqualTo(Sentence("", "cat", " and cat"))

        // Closer second occurrence wins over earlier one.
        val closerSecond = SentenceSegments.resolveManualSentence("cat and cat", "cat", 7, Language.ENGLISH)
        assertThat(closerSecond.wordFound).isTrue()
        assertThat(closerSecond.wordStartOffset).isEqualTo(8)
        assertThat(closerSecond.sentence).isEqualTo(Sentence("cat and ", "cat", ""))
    }

    @Test
    fun manualTextCollapsesLineBreaksByLanguageAndRejectsInvisibleOnlyInput() {
        assertThat(SentenceSegments.normalizeManualText("Line one.\r\nLine two.\nLine three.", Language.ENGLISH))
            .isEqualTo("Line one. Line two. Line three.")
        assertThat(SentenceSegments.normalizeManualText("今日は\n晴れた。\r\nよかった。", Language.JAPANESE))
            .isEqualTo("今日は晴れた。よかった。")
        assertThat(SentenceSegments.normalizeManualText("วันนี้อากาศดี\nไปเดินเล่น", Language.THAI))
            .isEqualTo("วันนี้อากาศดี ไปเดินเล่น")

        // Invisible-only strings are rejected, while meaningful text keeps ZWNJ/ZWJ intact.
        assertThat(SentenceSegments.isMeaningfulText("")).isFalse()
        assertThat(SentenceSegments.isMeaningfulText("   \t\n\u00A0")).isFalse()
        assertThat(SentenceSegments.isMeaningfulText("\u200B\u200C\u200D\u200E\u200F\uFEFF")).isFalse()
        assertThat(SentenceSegments.isMeaningfulText("کتاب\u200Cها")).isTrue()
        assertThat(SentenceSegments.normalizeManualText("کتاب\u200Cها", Language.PERSIAN)).isEqualTo("کتاب\u200Cها")
    }

    @Test
    fun resolveBoundariesDegradesCleanlyIfShrunkSpanExcludesAnotherWord() {
        val para = "朝、昼、夜。"
        val extractedNight = Sentence.extractWithRanges(para, para.indexOf("夜"), 1, Language.JAPANESE)
        // Suppose user previously shrunk span to only "朝、".
        val span = SourceSpan(SourceEndpoint(0, 0), SourceEndpoint(0, 2))
        val resolved = SentenceSegments.resolveBoundaries(
            allParagraphs = listOf(ContextParagraph(0, para)),
            targetParagraphIndex = 0,
            extracted = extractedNight,
            span = span,
            language = Language.JAPANESE,
        )
        assertThat(resolved).isNotNull()
        assertThat(resolved!!.sentence).isEqualTo(Sentence("", "", "朝、"))
        assertThat(resolved.wordFound).isFalse()
    }

    @Test
    fun withinParagraphLineBreaksCollapseOnBoundaryAssemblyAndPreserveClozeOffsets() {
        val para = "Line one.\nLine two."
        val extracted = Sentence.extractWithRanges(para, para.indexOf("one"), 3, Language.ENGLISH)
        val session = SentenceSegments.Session(
            allParagraphs = listOf(ContextParagraph(0, para)),
            targetParagraphIndex = 0,
            extracted = extracted,
            language = Language.ENGLISH,
        )
        assertThat(session.assemble().sentence).isEqualTo(Sentence("Line ", "one", "."))
        assertThat(session.expandEnd()).isTrue()
        val expanded = session.assemble()
        assertThat(expanded.sentence).isEqualTo(Sentence("Line ", "one", ". Line two."))
        assertThat(expanded.wordFound).isTrue()
        assertThat(expanded.wordStartOffset).isEqualTo(5)

        val resolved = SentenceSegments.resolveBoundaries(
            allParagraphs = listOf(ContextParagraph(0, para)),
            targetParagraphIndex = 0,
            extracted = extracted,
            span = expanded.span,
            language = Language.ENGLISH,
        )
        assertThat(resolved?.sentence).isEqualTo(Sentence("Line ", "one", ". Line two."))
        assertThat(resolved?.wordStartOffset).isEqualTo(5)

        // Japanese collapses within-paragraph newlines without adding a space.
        val jpPara = "最初の行。\n次の行。"
        val jpExtracted = Sentence.extractWithRanges(jpPara, jpPara.indexOf("次"), 1, Language.JAPANESE)
        val jpSession = SentenceSegments.Session(
            allParagraphs = listOf(ContextParagraph(0, jpPara)),
            targetParagraphIndex = 0,
            extracted = jpExtracted,
            language = Language.JAPANESE,
        )
        assertThat(jpSession.expandStart()).isTrue()
        val jpExpanded = jpSession.assemble()
        assertThat(jpExpanded.sentence).isEqualTo(Sentence("最初の行。", "次", "の行。"))
        assertThat(jpExpanded.wordStartOffset).isEqualTo(5)
    }

    @Test
    fun nonBreakingSpaceInThaiAndKhmerSplitsCleanlyWithoutTrailingNbspOrDoubleSpaces() {
        val khmer = "ខ្ញុំទៅ\u00A0សាលារៀន។"
        val khmerExtracted = Sentence.extractWithRanges(khmer, 0, "ខ្ញុំទៅ".length, Language.KHMER)
        val khmerSession = SentenceSegments.Session(
            allParagraphs = listOf(ContextParagraph(0, khmer)),
            targetParagraphIndex = 0,
            extracted = khmerExtracted,
            language = Language.KHMER,
        )
        assertThat(khmerSession.shrinkEnd()).isTrue()
        assertThat(khmerSession.assemble().sentence.text).isEqualTo("ខ្ញុំទៅ")

        val thai = "หนึ่ง\u00A0สอง\u00A0สาม"
        val thaiExtracted = Sentence.extractWithRanges(thai, 0, "หนึ่ง".length, Language.THAI)
        val thaiSession = SentenceSegments.Session(
            allParagraphs = listOf(ContextParagraph(0, thai)),
            targetParagraphIndex = 0,
            extracted = thaiExtracted,
            language = Language.THAI,
        )
        assertThat(thaiSession.assemble().sentence.text).isEqualTo("หนึ่ง")
        assertThat(thaiSession.expandEnd()).isTrue()
        assertThat(thaiSession.assemble().sentence.text).isEqualTo("หนึ่ง\u00A0สอง")
        assertThat(SentenceSegments.joinParagraphs("หนึ่ง\u00A0", "สอง", Language.THAI)).isEqualTo("หนึ่ง\u00A0สอง")
        assertThat(SentenceSegments.normalizeManualText("\u00A0hello\u00A0", Language.ENGLISH)).isEqualTo("hello")
    }

    @Test
    fun manualRematchAllowsQuotesElisionsAndHyphensWhileRejectingSubstringsAndContractions() {
        val asciiQuoted = SentenceSegments.resolveManualSentence("She said 'cat' today.", "cat", 10, Language.ENGLISH)
        assertThat(asciiQuoted.wordFound).isTrue()
        assertThat(asciiQuoted.sentence).isEqualTo(Sentence("She said '", "cat", "' today."))

        val curlyQuoted = SentenceSegments.resolveManualSentence("She said ‘cat’ today.", "cat", 10, Language.ENGLISH)
        assertThat(curlyQuoted.wordFound).isTrue()
        assertThat(curlyQuoted.sentence).isEqualTo(Sentence("She said ‘", "cat", "’ today."))

        val elided = SentenceSegments.resolveManualSentence("J'ai vu l'homme hier.", "homme", 10, Language.FRENCH)
        assertThat(elided.wordFound).isTrue()
        assertThat(elided.sentence).isEqualTo(Sentence("J'ai vu l'", "homme", " hier."))

        val hyphenated = SentenceSegments.resolveManualSentence("It is well-known.", "known", 11, Language.ENGLISH)
        assertThat(hyphenated.wordFound).isTrue()
        assertThat(hyphenated.sentence).isEqualTo(Sentence("It is well-", "known", "."))

        // Contraction stem "don" must not match inside "don't", while standalone "don" matches.
        val contraction = SentenceSegments.resolveManualSentence("I don't don hats.", "don", 2, Language.ENGLISH)
        assertThat(contraction.wordFound).isTrue()
        assertThat(contraction.sentence).isEqualTo(Sentence("I don't ", "don", " hats."))

        // Non-BMP prefix preserves UTF-16 offsets accurately.
        val emoji = SentenceSegments.resolveManualSentence("😀 cat 😀", "cat", 3, Language.ENGLISH)
        assertThat(emoji.wordFound).isTrue()
        assertThat(emoji.wordStartOffset).isEqualTo(3)
        assertThat(emoji.sentence).isEqualTo(Sentence("😀 ", "cat", " 😀"))

        // Thai cluster boundary check rejects a match that splits a combining vowel off its base consonant.
        val thaiCluster = SentenceSegments.resolveManualSentence("กิ", "ก", 0, Language.THAI)
        assertThat(thaiCluster.wordFound).isFalse()
    }

    @Test
    fun loadMoreStopsAtPreviewCharacterCap() {
        val big = "x".repeat(1_500) + "."
        val paragraphs = List(10) { i -> ContextParagraph(i, if (i == 5) "Target word." else big) }
        val extracted = Sentence.extractWithRanges("Target word.", 0, 6, Language.ENGLISH)
        val session = SentenceSegments.Session(paragraphs, 5, extracted, Language.ENGLISH)
        // Initial ±2 already loads 4 big paragraphs (6,004 chars) + target -> cap reached.
        assertThat(session.loadedCharCount).isAtLeast(SentenceSegments.MAX_PREVIEW_CHARS)
        assertThat(session.canLoadMoreBefore).isFalse()
        assertThat(session.canLoadMoreAfter).isFalse()
        assertThat(session.loadMoreBefore()).isFalse()
        assertThat(session.loadMoreAfter()).isFalse()
    }
}
