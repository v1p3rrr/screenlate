package com.vpr.screenlate.overlay.ai

import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.common.Language
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiContextHelperTest {

    @Test
    fun hasSentenceContextRejectsSingleWordOrPunctuationOnly() {
        assertFalse(AiContextHelper.hasSentenceContext(null, "食べる"))
        assertFalse(AiContextHelper.hasSentenceContext("", "食べる"))
        assertFalse(AiContextHelper.hasSentenceContext("   ", "食べる"))
        assertFalse(AiContextHelper.hasSentenceContext("食べる", "食べる"))
        assertFalse(AiContextHelper.hasSentenceContext("「食べる。」", "食べる"))
        assertFalse(AiContextHelper.hasSentenceContext("  eat! ", "eat"))
        assertFalse(AiContextHelper.hasSentenceContext("食べる", "食べた", headword = "食べる"))
        assertTrue(AiContextHelper.hasSentenceContext("りんごを食べる。", "食べる"))
        assertTrue(AiContextHelper.hasSentenceContext("I eat apples.", "eat"))
    }

    @Test
    fun resolveAnswerLanguageNameHandlesInterfaceTagAndCustom() {
        assertEquals("Russian", AiContextHelper.resolveAnswerLanguageName(AiAnswerLanguage.Interface, Locale.forLanguageTag("ru")))
        assertEquals("Japanese", AiContextHelper.resolveAnswerLanguageName(AiAnswerLanguage.Tag("ja"), Locale.ENGLISH))
        assertEquals("Simple English (B1)", AiContextHelper.resolveAnswerLanguageName(AiAnswerLanguage.Custom("  Simple English (B1) "), Locale.ENGLISH))
        assertEquals("English", AiContextHelper.resolveAnswerLanguageName(AiAnswerLanguage.Custom("   "), Locale.ENGLISH))
    }

    @Test
    fun buildPromptContextComputesOccurrenceSnippetWhenWordRepeats() {
        val ctx = AiContextHelper.buildPromptContext(
            word = "走る",
            headword = "走る",
            reading = "はしる",
            sentence = "犬が走る、猫も走る。",
            sourceLanguage = Language.JAPANESE,
            answerLanguage = AiAnswerLanguage.Custom("Simplified Russian"),
            appLocale = Locale.ENGLISH,
            wordStartOffset = 7,
        )
        assertEquals("走る", ctx.word)
        assertEquals("Simplified Russian", ctx.answerLanguageName)
        assertEquals("Japanese", ctx.sourceLanguageName)
        assertTrue(ctx.hasSentenceContext)
        assertNotNull(ctx.wordOccurrenceSnippet)
        assertTrue(ctx.wordOccurrenceSnippet!!.contains("猫も"))

        val single = AiContextHelper.buildPromptContext(
            word = "走る",
            headword = "走る",
            reading = "はしる",
            sentence = "犬が走る。",
            sourceLanguage = Language.JAPANESE,
            answerLanguage = AiAnswerLanguage.Interface,
            appLocale = Locale.ENGLISH,
            wordStartOffset = 2,
        )
        assertNull(single.wordOccurrenceSnippet)
    }
}
