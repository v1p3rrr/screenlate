package com.vpr.screenlate.home

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.ai.AiBuiltInPrompts
import com.vpr.screenlate.core.ai.AiExternalApp
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.AiSettings
import com.vpr.screenlate.core.ai.AiTargetRef
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import org.junit.Test

class MissingExternalAppsTest {
    private val appA = AiExternalApp(id = "a", packageName = "com.example.a", label = "App A")
    private val appB = AiExternalApp(id = "b", packageName = "com.example.b", label = "App B")
    private val appC = AiExternalApp(id = "c", packageName = "com.example.c", label = "App C")

    @Test
    fun `reports uninstalled global default external app without duplicates`() {
        val settings = AiSettings(
            externalApps = listOf(appA, appB),
            defaultTarget = AiTargetRef.ExternalApp(appA.id),
            scenarios = AiBuiltInPrompts.defaultScenarios(),
        )
        val missing = findMissingUsedExternalAiApps(settings) { pkg -> pkg == appB.packageName }
        assertThat(missing).containsExactly("App A")
    }

    @Test
    fun `reports uninstalled app bound to an enabled scenario and ignores disabled or unused apps`() {
        val scenarios = listOf(
            AiScenario(
                id = "enabled_b",
                customTitle = "Enabled",
                systemPrompt = "",
                userPrompt = "{word}",
                enabled = true,
                target = AiTargetRef.ExternalApp(appB.id),
            ),
            AiScenario(
                id = "disabled_c",
                customTitle = "Disabled",
                systemPrompt = "",
                userPrompt = "{word}",
                enabled = false,
                target = AiTargetRef.ExternalApp(appC.id),
            ),
            AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE),
        )
        val settings = AiSettings(
            externalApps = listOf(appA, appB, appC),
            defaultTarget = AiTargetRef.CopyPrompt,
            scenarios = scenarios,
        )
        // All three are uninstalled, but only appB is actively used by an enabled scenario.
        val missing = findMissingUsedExternalAiApps(settings) { false }
        assertThat(missing).containsExactly("App B")
    }

    @Test
    fun `returns empty list when all used external apps are installed`() {
        val settings = AiSettings(
            externalApps = listOf(appA),
            defaultTarget = AiTargetRef.ExternalApp(appA.id),
            scenarios = AiBuiltInPrompts.defaultScenarios(),
        )
        val missing = findMissingUsedExternalAiApps(settings) { true }
        assertThat(missing).isEmpty()
    }
}
