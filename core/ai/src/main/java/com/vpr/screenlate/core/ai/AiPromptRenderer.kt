package com.vpr.screenlate.core.ai

/** Input values used to render an [AiScenario] prompt template. */
data class AiPromptContext(
    val word: String,
    val headword: String?,
    val reading: String?,
    val sentence: String?,
    val sourceLanguageName: String,
    val answerLanguageName: String,
    val hasSentenceContext: Boolean,
    val wordOccurrenceSnippet: String? = null,
)

/**
 * Rendered prompt ready for both API adapters ([systemPrompt], [userPrompt]) and future external
 * chat-app handoff or clipboard copy ([combinedText]).
 */
data class RenderedPrompt(
    val systemPrompt: String?,
    val userPrompt: String,
    val combinedText: String,
)

/** Supported template variables and validation helpers for AI scenario prompts. */
object AiTemplateVariables {
    const val WORD = "word"
    const val HEADWORD = "headword"
    const val READING = "reading"
    const val SENTENCE = "sentence"
    const val SOURCE_LANGUAGE = "source_language"
    const val ANSWER_LANGUAGE = "answer_language"

    val ALL: List<String> = listOf(
        WORD,
        HEADWORD,
        READING,
        SENTENCE,
        SOURCE_LANGUAGE,
        ANSWER_LANGUAGE,
    )

    val TOKENS: List<String> = ALL.map { "{$it}" }

    private val KNOWN_SET: Set<String> = ALL.toSet()

    // Android's ICU regex engine requires escaping the closing brace `}`.
    internal val PLACEHOLDER_REGEX = Regex("""\{([a-zA-Z0-9_]+)\}""")

    /** Returns unknown `{name}` placeholder tokens present in [template], preserving order. */
    fun findUnknownPlaceholders(template: String): Set<String> {
        val unknown = LinkedHashSet<String>()
        for (match in PLACEHOLDER_REGEX.findAll(template)) {
            val name = match.groupValues[1]
            if (name !in KNOWN_SET) {
                unknown += match.value
            }
        }
        return unknown
    }

    /** True when either prompt template references `{sentence}`. */
    fun referencesSentence(scenario: AiScenario): Boolean =
        "{$SENTENCE}" in scenario.systemPrompt || "{$SENTENCE}" in scenario.userPrompt

    /** True when either prompt template references `{word}`. */
    fun referencesWord(scenario: AiScenario): Boolean =
        "{$WORD}" in scenario.systemPrompt || "{$WORD}" in scenario.userPrompt
}

/**
 * Renders [AiScenario] prompt templates in a single pass with conditional metadata cleanup and
 * optional repeated-word occurrence disambiguation.
 */
object AiPromptRenderer {
    private val PAREN_METADATA_REGEX = Regex("""\s*\(([^()\n]*\{(?:headword|reading)\}[^()\n]*)\)""")
    private val DICTIONARY_FORM_CLAUSE = Regex("""^dictionary\s+form\s*:\s*\{headword\}$""", RegexOption.IGNORE_CASE)
    private val READING_CLAUSE = Regex("""^reading\s*:\s*\{reading\}$""", RegexOption.IGNORE_CASE)

    fun render(scenario: AiScenario, context: AiPromptContext): RenderedPrompt {
        val word = context.word.trim()
        val resolvedHeadword = context.headword?.trim()?.takeIf { it.isNotEmpty() } ?: word
        val resolvedReading = context.reading?.trim().orEmpty()
        val resolvedSentence = context.sentence?.trim().orEmpty()

        val values = mapOf(
            AiTemplateVariables.WORD to word,
            AiTemplateVariables.HEADWORD to resolvedHeadword,
            AiTemplateVariables.READING to resolvedReading,
            AiTemplateVariables.SENTENCE to resolvedSentence,
            AiTemplateVariables.SOURCE_LANGUAGE to context.sourceLanguageName.trim(),
            AiTemplateVariables.ANSWER_LANGUAGE to context.answerLanguageName.trim(),
        )

        val headwordRedundant = resolvedHeadword == word
        val readingBlank = resolvedReading.isEmpty()

        val systemRaw = scenario.systemPrompt.trim()
        val renderedSystem = if (systemRaw.isEmpty()) {
            null
        } else {
            substituteSinglePass(cleanConditionalMetadata(systemRaw, headwordRedundant, readingBlank), values)
                .trim()
                .takeIf { it.isNotEmpty() }
        }

        val userCleaned = cleanConditionalMetadata(scenario.userPrompt.trim(), headwordRedundant, readingBlank)
        val userBase = substituteSinglePass(userCleaned, values).trim()
        val snippet = context.wordOccurrenceSnippet?.trim()?.takeIf { it.isNotEmpty() }
        val renderedUser = if (
            snippet != null &&
            AiTemplateVariables.referencesWord(scenario) &&
            AiTemplateVariables.referencesSentence(scenario)
        ) {
            "$userBase\nTarget occurrence in context: $snippet"
        } else {
            userBase
        }

        val combined = if (renderedSystem != null) {
            "$renderedSystem\n\n$renderedUser"
        } else {
            renderedUser
        }

        return RenderedPrompt(
            systemPrompt = renderedSystem,
            userPrompt = renderedUser,
            combinedText = combined,
        )
    }

    /**
     * Computes a short surrounding occurrence snippet when [word] occurs two or more times inside
     * [sentence], helping the model disambiguate which occurrence was selected.
     *
     * @param occurrenceIndex optional character index of the selected occurrence inside [sentence].
     */
    fun computeOccurrenceSnippet(
        sentence: String,
        word: String,
        occurrenceIndex: Int? = null,
    ): String? {
        if (sentence.isBlank() || word.isBlank()) return null
        val positions = ArrayList<Int>()
        var searchFrom = 0
        while (searchFrom <= sentence.length - word.length) {
            val idx = sentence.indexOf(word, startIndex = searchFrom)
            if (idx < 0) break
            positions += idx
            searchFrom = idx + word.length.coerceAtLeast(1)
        }
        if (positions.size < 2) return null

        val targetStart = when {
            occurrenceIndex == null -> positions.first()
            occurrenceIndex in positions -> occurrenceIndex
            else -> positions.minByOrNull { kotlin.math.abs(it - occurrenceIndex) } ?: positions.first()
        }
        val targetEnd = (targetStart + word.length).coerceAtMost(sentence.length)
        val windowStart = (targetStart - SNIPPET_RADIUS).coerceAtLeast(0)
        val windowEnd = (targetEnd + SNIPPET_RADIUS).coerceAtMost(sentence.length)

        val before = sentence.substring(windowStart, targetStart)
        val matched = sentence.substring(targetStart, targetEnd)
        val after = sentence.substring(targetEnd, windowEnd)
        val prefix = if (windowStart > 0) "…" else ""
        val suffix = if (windowEnd < sentence.length) "…" else ""
        return "$prefix$before[$matched]$after$suffix"
    }

    private fun cleanConditionalMetadata(
        template: String,
        headwordRedundant: Boolean,
        readingBlank: Boolean,
    ): String {
        if (!headwordRedundant && !readingBlank) return template
        return PAREN_METADATA_REGEX.replace(template) { match ->
            val inner = match.groupValues[1]
            val kept = inner.split(',')
                .map { it.trim() }
                .filter { clause ->
                    if (clause.isEmpty()) return@filter false
                    if (headwordRedundant && DICTIONARY_FORM_CLAUSE.matches(clause)) return@filter false
                    if (readingBlank && READING_CLAUSE.matches(clause)) return@filter false
                    true
                }
            if (kept.isEmpty()) "" else " (${kept.joinToString(", ")})"
        }
    }

    private fun substituteSinglePass(template: String, values: Map<String, String>): String =
        AiTemplateVariables.PLACEHOLDER_REGEX.replace(template) { match ->
            values[match.groupValues[1]] ?: match.value
        }

    private const val SNIPPET_RADIUS = 14
}
