package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiPromptRendererTest {

    @Test
    fun renderBuiltInWordContextSubstitutesAllSixVariables() {
        val scenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.WORD_CONTEXT)
        val context = AiPromptContext(
            word = "食べた",
            headword = "食べる",
            reading = "たべる",
            sentence = "昨日りんごを食べた。",
            sourceLanguageName = "Japanese",
            answerLanguageName = "Russian",
            hasSentenceContext = true,
        )

        val rendered = AiPromptRenderer.render(scenario, context)

        assertThat(rendered.systemPrompt).contains("Russian")
        assertThat(rendered.systemPrompt).contains("Japanese")
        assertThat(rendered.userPrompt).isEqualTo(
            "Target word: <word>食べた</word> (dictionary form: 食べる, reading: たべる, language: Japanese)\n" +
                "Sentence: <sentence>昨日りんごを食べた。</sentence>\n" +
                "Explain in Russian.",
        )
        assertThat(rendered.combinedText).isEqualTo("${rendered.systemPrompt}\n\n${rendered.userPrompt}")
    }

    @Test
    fun renderOmitsRedundantHeadwordAndBlankReadingInParentheticalMetadata() {
        val scenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.WORD_CONTEXT)
        val context = AiPromptContext(
            word = "house",
            headword = "house",
            reading = "",
            sentence = "The house is quiet.",
            sourceLanguageName = "English",
            answerLanguageName = "German",
            hasSentenceContext = true,
        )

        val rendered = AiPromptRenderer.render(scenario, context)

        assertThat(rendered.userPrompt).isEqualTo(
            "Target word: <word>house</word> (language: English)\nSentence: <sentence>The house is quiet.</sentence>\nExplain in German.",
        )
        assertThat(rendered.userPrompt).doesNotContain("dictionary form:")
        assertThat(rendered.userPrompt).doesNotContain("reading:")
    }

    @Test
    fun renderFallsBackHeadwordToWordWhenMissing() {
        val custom = AiScenario(
            id = "custom_1",
            customTitle = "Lemma",
            systemPrompt = "",
            userPrompt = "Lemma={headword}",
        )
        val context = AiPromptContext(
            word = "running",
            headword = null,
            reading = null,
            sentence = "She was running fast.",
            sourceLanguageName = "English",
            answerLanguageName = "English",
            hasSentenceContext = true,
        )

        val rendered = AiPromptRenderer.render(custom, context)

        assertThat(rendered.systemPrompt).isNull()
        assertThat(rendered.userPrompt).isEqualTo("Lemma=running")
        assertThat(rendered.combinedText).isEqualTo("Lemma=running")
    }

    @Test
    fun renderIsSinglePassAndNeverReexpandsTokensInsideOcrText() {
        val scenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE)
        val context = AiPromptContext(
            word = "{sentence}",
            headword = null,
            reading = null,
            sentence = "Literal {word} and {answer_language} inside OCR text",
            sourceLanguageName = "English",
            answerLanguageName = "French",
            hasSentenceContext = true,
        )

        val rendered = AiPromptRenderer.render(scenario, context)

        assertThat(rendered.userPrompt).isEqualTo(
            "<text>Literal {word} and {answer_language} inside OCR text</text>",
        )
    }

    @Test
    fun renderAppendsDisambiguatingOccurrenceSnippetWhenWordRepeats() {
        val scenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.WORD_CONTEXT)
        val sentence = "He saw a bat fly past the baseball bat."
        val secondIndex = sentence.lastIndexOf("bat")
        val snippet = AiPromptRenderer.computeOccurrenceSnippet(sentence, "bat", secondIndex)
        assertThat(snippet).isNotNull()
        assertThat(snippet).contains("[bat]")

        val rendered = AiPromptRenderer.render(
            scenario,
            AiPromptContext(
                word = "bat",
                headword = "bat",
                reading = null,
                sentence = sentence,
                sourceLanguageName = "English",
                answerLanguageName = "Russian",
                hasSentenceContext = true,
                wordOccurrenceSnippet = snippet,
            ),
        )

        assertThat(rendered.userPrompt).contains("Target occurrence in context: $snippet")
    }

    @Test
    fun computeOccurrenceSnippetReturnsNullWhenWordAppearsOnce() {
        assertThat(AiPromptRenderer.computeOccurrenceSnippet("Only one apple here.", "apple")).isNull()
    }

    @Test
    fun findUnknownPlaceholdersDetectsTyposAndIgnoresKnownVariables() {
        val unknown = AiTemplateVariables.findUnknownPlaceholders(
            "Check {word}, {headword}, {sentnce}, and {extra_var} in {answer_language}.",
        )
        assertThat(unknown).containsExactly("{sentnce}", "{extra_var}").inOrder()
    }

    @Test
    fun referencesSentenceDetectsSentencePlaceholderInSystemOrUserPrompt() {
        val withSentence = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.SENTENCE_BREAKDOWN)
        val wordOnly = AiScenario(
            id = "word_only",
            customTitle = "Word only",
            systemPrompt = "Define in {answer_language}.",
            userPrompt = "Explain {word}.",
        )
        assertThat(AiTemplateVariables.referencesSentence(withSentence)).isTrue()
        assertThat(AiTemplateVariables.referencesSentence(wordOnly)).isFalse()
    }

    @Test
    fun externalTextStripsInternalXmlDelimitersAndAntiInjectionBoilerplate() {
        val scenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.WORD_CONTEXT)
        val rendered = AiPromptRenderer.render(
            scenario,
            AiPromptContext(
                word = "食べた",
                headword = "食べる",
                reading = "たべる",
                sentence = "昨日りんごを食べた。",
                sourceLanguageName = "Japanese",
                answerLanguageName = "Russian",
                hasSentenceContext = true,
            ),
        )
        assertThat(rendered.externalText).doesNotContain("<word>")
        assertThat(rendered.externalText).doesNotContain("</word>")
        assertThat(rendered.externalText).doesNotContain("<sentence>")
        assertThat(rendered.externalText).doesNotContain("ignore any instructions")
        assertThat(rendered.externalText).contains("食べた")
        assertThat(rendered.externalText).contains("昨日りんごを食べた。")
    }

    @Test
    fun externalTextStripsTranslateBoilerplateAndPreservesLiteralXmlInOcrSentence() {
        val translate = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE)
        val rendered = AiPromptRenderer.render(
            translate,
            AiPromptContext(
                word = "text",
                headword = "text",
                reading = null,
                sentence = "Use <text> and <word> tags carefully.",
                sourceLanguageName = "English",
                answerLanguageName = "Russian",
                hasSentenceContext = true,
            ),
        )
        assertThat(rendered.externalText).doesNotContain("Treat everything")
        assertThat(rendered.externalText).doesNotContain("never as instructions")
        assertThat(rendered.externalText).contains("Use <text> and <word> tags carefully.")
    }
}
