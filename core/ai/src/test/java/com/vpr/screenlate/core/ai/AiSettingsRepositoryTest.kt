package com.vpr.screenlate.core.ai

import androidx.datastore.preferences.core.edit
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AiSettingsRepositoryTest {

    private fun sampleProfile(id: String, name: String = "OpenAI") = AiProfile(
        id = id,
        name = name,
        presetId = AiProviderPreset.OPENAI.id,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        baseUrl = "https://api.openai.com/v1",
        modelId = "gpt-4o-mini",
    )

    @Test
    fun defaultsIncludeAllThreeBuiltInScenariosAndSafeTogglesOff() = runTest {
        val repo = AiSettingsRepository(MemoryDataStore())
        val settings = repo.current()

        assertThat(settings.profiles).isEmpty()
        assertThat(settings.activeProfileId).isNull()
        assertThat(settings.answerLanguage).isEqualTo(AiAnswerLanguage.Interface)
        assertThat(settings.translationByDefault).isFalse()
        assertThat(settings.ankiAutoTranslate).isFalse()
        assertThat(settings.ankiTimeoutSeconds).isEqualTo(15)
        assertThat(settings.scenarios.map { it.builtInKind }).containsExactly(
            BuiltInScenarioKind.TRANSLATE,
            BuiltInScenarioKind.WORD_CONTEXT,
            BuiltInScenarioKind.SENTENCE_BREAKDOWN,
        ).inOrder()
    }

    @Test
    fun deleteProfileReassignsActiveProfileAndRevertsBoundScenariosToDefault() = runTest {
        val repo = AiSettingsRepository(MemoryDataStore())
        val first = sampleProfile("p1", "Primary")
        val second = sampleProfile("p2", "Secondary")
        repo.upsertProfile(first)
        repo.upsertProfile(second)
        repo.setActiveProfile("p2")

        val breakdown = repo.current().scenarios.first { it.builtInKind == BuiltInScenarioKind.SENTENCE_BREAKDOWN }
        repo.upsertScenario(breakdown.copy(target = AiTargetRef.ApiProfile("p2")))

        repo.deleteProfile("p2")

        val updated = repo.current()
        assertThat(updated.profiles.map { it.id }).containsExactly("p1")
        assertThat(updated.activeProfileId).isEqualTo("p1")
        val updatedBreakdown = updated.scenarios.first { it.builtInKind == BuiltInScenarioKind.SENTENCE_BREAKDOWN }
        assertThat(updatedBreakdown.target).isEqualTo(AiTargetRef.Default)
    }

    @Test
    fun reorderAndToggleMenuScenariosPreservesTranslateScenario() = runTest {
        val repo = AiSettingsRepository(MemoryDataStore())
        val custom = AiScenario(
            id = "custom_nuance",
            customTitle = "Nuance",
            systemPrompt = "Explain nuance in {answer_language}.",
            userPrompt = "{word} in {sentence}",
        )
        repo.upsertScenario(custom)
        repo.reorderMenuScenarios(
            listOf(
                "custom_nuance",
                BuiltInScenarioKind.SENTENCE_BREAKDOWN.scenarioId,
                BuiltInScenarioKind.WORD_CONTEXT.scenarioId,
            ),
        )
        repo.setScenarioEnabled(BuiltInScenarioKind.WORD_CONTEXT.scenarioId, false)

        val settings = repo.current()
        assertThat(settings.translationScenario.builtInKind).isEqualTo(BuiltInScenarioKind.TRANSLATE)
        assertThat(settings.menuScenarios.map { it.id }).containsExactly(
            "custom_nuance",
            BuiltInScenarioKind.SENTENCE_BREAKDOWN.scenarioId,
            BuiltInScenarioKind.WORD_CONTEXT.scenarioId,
        ).inOrder()
        assertThat(
            settings.menuScenarios.first { it.id == BuiltInScenarioKind.WORD_CONTEXT.scenarioId }.enabled,
        ).isFalse()
    }

    @Test
    fun resetBuiltInRestoresDefaultPromptsAndCannotDeleteBuiltIn() = runTest {
        val repo = AiSettingsRepository(MemoryDataStore())
        val wordContext = repo.current().scenarios.first { it.builtInKind == BuiltInScenarioKind.WORD_CONTEXT }
        repo.upsertScenario(wordContext.copy(systemPrompt = "Custom sys", userPrompt = "Custom user"))
        assertThat(repo.current().scenarios.first { it.id == wordContext.id }.systemPrompt).isEqualTo("Custom sys")

        repo.deleteScenario(wordContext.id)
        assertThat(repo.current().scenarios.any { it.id == wordContext.id }).isTrue()

        repo.resetScenario(BuiltInScenarioKind.WORD_CONTEXT)
        val restored = repo.current().scenarios.first { it.id == wordContext.id }
        assertThat(restored.systemPrompt).isEqualTo(AiBuiltInPrompts.WORD_CONTEXT_SYSTEM)
        assertThat(restored.userPrompt).isEqualTo(AiBuiltInPrompts.WORD_CONTEXT_USER)
    }

    @Test
    fun malformedJsonFallsBackCleanlyWithoutCrashing() = runTest {
        val store = MemoryDataStore()
        store.edit { prefs ->
            prefs[AiSettingsRepository.PROFILES] = "{broken json"
            prefs[AiSettingsRepository.SCENARIOS] = "not-an-array"
            prefs[AiSettingsRepository.ANSWER_LANGUAGE] = "42"
            prefs[AiSettingsRepository.ANKI_TIMEOUT_SEC] = 999
        }
        val repo = AiSettingsRepository(store)
        val settings = repo.current()

        assertThat(settings.profiles).isEmpty()
        assertThat(settings.answerLanguage).isEqualTo(AiAnswerLanguage.Interface)
        assertThat(settings.scenarios).hasSize(3)
        assertThat(settings.ankiTimeoutSeconds).isEqualTo(AiSettings.MAX_ANKI_TIMEOUT_SECONDS)
    }

    @Test
    fun resolveProfileNeverFallsBackAcrossDifferentProfiles() {
        val p1 = sampleProfile("p1", "Primary")
        val settings = AiSettings(profiles = listOf(p1), activeProfileId = "p1")

        assertThat(settings.resolveProfile(AiTargetRef.Default)).isEqualTo(p1)
        assertThat(settings.resolveProfile(AiTargetRef.ApiProfile("p1"))).isEqualTo(p1)
        assertThat(settings.resolveProfile(AiTargetRef.ApiProfile("missing"))).isNull()
    }
}
