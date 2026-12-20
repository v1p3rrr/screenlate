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

    @Test
    fun externalAppDefaultWorksWithoutApiProfileAndNeverEnablesAutoTranslation() {
        val externalApp = AiExternalApp(
            id = "ext_1",
            packageName = "com.example.chat",
            label = "Chat App",
            delivery = AiExternalDeliveryMode.AUTO,
        )
        val settings = AiSettings(
            externalApps = listOf(externalApp),
            defaultTarget = AiTargetRef.ExternalApp("ext_1"),
        )

        assertThat(availability.isAiTranslationAvailable(settings, offline = false)).isFalse()
        val scenarios = availability.availableMenuScenarios(settings, offline = false, hasSentenceContext = true)
        assertThat(scenarios.map { it.id }).containsExactly(
            BuiltInScenarioKind.TRANSLATE.scenarioId,
            BuiltInScenarioKind.WORD_CONTEXT.scenarioId,
            BuiltInScenarioKind.SENTENCE_BREAKDOWN.scenarioId,
        ).inOrder()
        assertThat(availability.isPopupAiVisible(settings, offline = true, hasSentenceContext = true)).isTrue()
    }

    @Test
    fun copyPromptTargetRemainsAvailableInOfflineModeWhileApiScenariosHide() {
        val copyScenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.WORD_CONTEXT)
            .copy(target = AiTargetRef.CopyPrompt)
        val apiScenario = AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.SENTENCE_BREAKDOWN)
            .copy(target = AiTargetRef.Default)
        val settings = AiSettings(
            profiles = listOf(configuredProfile),
            activeProfileId = configuredProfile.id,
            defaultTarget = AiTargetRef.ApiProfile(configuredProfile.id),
            scenarios = listOf(
                AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE),
                copyScenario,
                apiScenario,
            ),
        )

        val offlineScenarios = availability.availableMenuScenarios(settings, offline = true, hasSentenceContext = true)
        assertThat(offlineScenarios.map { it.id }).containsExactly(BuiltInScenarioKind.WORD_CONTEXT.scenarioId)
        assertThat(availability.isAiTranslationAvailable(settings, offline = true)).isFalse()
    }
}
