package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiAvailabilityTest {

    private val availability = AiAvailability()

    private val configuredProfile = AiProfile(
        id = "p1",
        name = "Local",
        presetId = AiProviderPreset.OLLAMA.id,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        baseUrl = "http://127.0.0.1:11434/v1",
        modelId = "llama3.2",
    )

    @Test
    fun unconfiguredHidesPopupAiAndDisablesAiTranslation() {
        val settings = AiSettings()
        assertThat(availability.isPopupAiVisible(settings, offline = false, hasSentenceContext = true)).isFalse()
        assertThat(availability.availableMenuScenarios(settings, offline = false, hasSentenceContext = true)).isEmpty()
        assertThat(availability.isAiTranslationAvailable(settings, offline = false)).isFalse()
    }

    @Test
    fun offlineModeHidesPopupAiAndDisablesAiTranslation() {
        val settings = AiSettings(profiles = listOf(configuredProfile), activeProfileId = configuredProfile.id)
        assertThat(availability.isPopupAiVisible(settings, offline = true, hasSentenceContext = true)).isFalse()
        assertThat(availability.availableMenuScenarios(settings, offline = true, hasSentenceContext = true)).isEmpty()
        assertThat(availability.isAiTranslationAvailable(settings, offline = true)).isFalse()
    }

    @Test
    fun singleWordLookupHidesSentenceRequiringScenariosAndKeepsWordOnlyScenarios() {
        val wordOnly = AiScenario(
            id = "word_only",
            customTitle = "Etymology",
            systemPrompt = "Explain etymology in {answer_language}.",
            userPrompt = "Word: {word}",
        )
        val settings = AiSettings(
            profiles = listOf(configuredProfile),
            activeProfileId = configuredProfile.id,
            scenarios = AiBuiltInPrompts.defaultScenarios() + wordOnly,
        )

        val withSentence = availability.availableMenuScenarios(settings, offline = false, hasSentenceContext = true)
        assertThat(withSentence.map { it.id }).containsExactly(
            BuiltInScenarioKind.WORD_CONTEXT.scenarioId,
            BuiltInScenarioKind.SENTENCE_BREAKDOWN.scenarioId,
            "word_only",
        ).inOrder()

        val withoutSentence = availability.availableMenuScenarios(settings, offline = false, hasSentenceContext = false)
        assertThat(withoutSentence.map { it.id }).containsExactly("word_only")
        assertThat(availability.isPopupAiVisible(settings, offline = false, hasSentenceContext = false)).isTrue()
    }

    @Test
    fun singleWordLookupWithOnlyBuiltInScenariosHidesPopupAiButtonCompletely() {
        val settings = AiSettings(profiles = listOf(configuredProfile), activeProfileId = configuredProfile.id)
        assertThat(availability.isPopupAiVisible(settings, offline = false, hasSentenceContext = false)).isFalse()
        assertThat(availability.isPopupAiVisible(settings, offline = false, hasSentenceContext = true)).isTrue()
    }
}
