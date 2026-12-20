package com.vpr.screenlate.overlay.ai

import android.content.Context
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiPromptContext
import com.vpr.screenlate.core.ai.AiPromptRenderer
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.core.translate.TranslationLanguages
import com.vpr.screenlate.overlay.R
import java.util.Locale

/**
 * Pure helpers for building AI popup menu items and prompt contexts from the active lookup view.
 */
object AiContextHelper {

    /**
     * Returns true only when [sentence] contains meaningful surrounding context beyond the single looked-up [word]
     * (or its dictionary [headword]). When false, `{sentence}`-dependent scenarios are hidden from the popup AI menu.
     */
    fun hasSentenceContext(sentence: String?, word: String, headword: String? = null): Boolean {
        val raw = sentence?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val normalizedSentence = stripPunctuationAndSpace(raw)
        if (normalizedSentence.isEmpty()) return false
        val normalizedWord = stripPunctuationAndSpace(word)
        if (normalizedWord.isNotEmpty() && normalizedSentence.equals(normalizedWord, ignoreCase = true)) {
            return false
        }
        val normalizedHeadword = stripPunctuationAndSpace(headword.orEmpty())
        if (normalizedHeadword.isNotEmpty() && normalizedSentence.equals(normalizedHeadword, ignoreCase = true)) {
            return false
        }
        return true
    }

    /** Resolves the human-readable answer language name for `{answer_language}` in non-translation AI prompts. */
    fun resolveAnswerLanguageName(language: AiAnswerLanguage, appLocale: Locale): String = when (language) {
        AiAnswerLanguage.Interface -> {
            val tag = appLocale.toLanguageTag()
            TranslationLanguages.of(tag)?.englishName
                ?: Language.of(appLocale.language)?.displayName(Locale.ENGLISH)
                ?: appLocale.getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
        }
        is AiAnswerLanguage.Tag -> {
            TranslationLanguages.of(language.bcp47)?.englishName
                ?: Language.of(language.bcp47)?.displayName(Locale.ENGLISH)
                ?: languageName(language.bcp47, Locale.ENGLISH).ifBlank { language.bcp47 }
        }
        is AiAnswerLanguage.Custom -> language.name.trim().ifBlank { "English" }
    }

    /** Localized display title for an AI scenario shown in the popup menu and AI panel header. */
    fun scenarioTitle(context: Context, scenario: AiScenario): String = when (scenario.builtInKind) {
        BuiltInScenarioKind.WORD_CONTEXT -> context.getString(R.string.overlay_ai_scenario_word_context)
        BuiltInScenarioKind.SENTENCE_BREAKDOWN -> context.getString(R.string.overlay_ai_scenario_sentence_breakdown)
        BuiltInScenarioKind.TRANSLATE -> context.getString(R.string.translation_service_ai)
        null -> scenario.customTitle
    }

    /** Builds an [AiPromptContext] for a popup lookup, including occurrence disambiguation when needed. */
    fun buildPromptContext(
        word: String,
        headword: String?,
        reading: String?,
        sentence: String?,
        sourceLanguage: Language,
        answerLanguage: AiAnswerLanguage,
        appLocale: Locale,
        wordStartOffset: Int? = null,
    ): AiPromptContext {
        val cleanWord = word.trim()
        val cleanHeadword = headword?.trim()?.ifEmpty { null }
        val cleanSentence = sentence?.trim()?.ifEmpty { null }
        val hasSentence = hasSentenceContext(cleanSentence, cleanWord, cleanHeadword)
        val occurrenceSnippet = if (hasSentence && cleanSentence != null && cleanWord.isNotEmpty()) {
            AiPromptRenderer.computeOccurrenceSnippet(
                sentence = cleanSentence,
                word = cleanWord,
                occurrenceIndex = wordStartOffset,
            )
        } else {
            null
        }
        return AiPromptContext(
            word = cleanWord,
            headword = cleanHeadword,
            reading = reading?.trim()?.ifEmpty { null },
            sentence = cleanSentence,
            sourceLanguageName = sourceLanguage.displayName(Locale.ENGLISH),
            answerLanguageName = resolveAnswerLanguageName(answerLanguage, appLocale),
            hasSentenceContext = hasSentence,
            wordOccurrenceSnippet = occurrenceSnippet,
        )
    }

    private fun stripPunctuationAndSpace(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val type = Character.getType(cp)
            val isIgnorable = Character.isWhitespace(cp) ||
                type == Character.SPACE_SEPARATOR.toInt() ||
                type == Character.LINE_SEPARATOR.toInt() ||
                type == Character.PARAGRAPH_SEPARATOR.toInt() ||
                type == Character.CONNECTOR_PUNCTUATION.toInt() ||
                type == Character.DASH_PUNCTUATION.toInt() ||
                type == Character.START_PUNCTUATION.toInt() ||
                type == Character.END_PUNCTUATION.toInt() ||
                type == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
                type == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
                type == Character.OTHER_PUNCTUATION.toInt()
            if (!isIgnorable) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return out.toString()
    }
}
