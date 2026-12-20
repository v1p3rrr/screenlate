package com.vpr.screenlate.core.ai

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized availability policy for AI actions in the popup and translation cascade.
 * Decouples UI visibility from specific transport mechanisms so future external-app targets
 * can plug into [AiTargetRef] without rewriting popup visibility logic.
 */
@Singleton
class AiAvailability @Inject constructor() {
    /** Whether AI sentence translation is ready to run (online with a configured bound or active profile). */
    fun isAiTranslationAvailable(settings: AiSettings, offline: Boolean): Boolean {
        if (offline) return false
        return settings.resolveProfile(settings.translationScenario.target)?.isConfigured == true
    }

    /**
     * Enabled popup AI menu scenarios applicable to the current lookup context.
     * Excludes sentence translation and hides `{sentence}`-dependent scenarios when no surrounding
     * sentence context exists.
     */
    fun availableMenuScenarios(
        settings: AiSettings,
        offline: Boolean,
        hasSentenceContext: Boolean,
    ): List<AiScenario> {
        if (offline) return emptyList()
        return settings.menuScenarios.filter { scenario ->
            scenario.enabled &&
                settings.resolveProfile(scenario.target)?.isConfigured == true &&
                (hasSentenceContext || !AiTemplateVariables.referencesSentence(scenario))
        }
    }

    /** Whether the popup header AI button should be shown for the current lookup context. */
    fun isPopupAiVisible(
        settings: AiSettings,
        offline: Boolean,
        hasSentenceContext: Boolean,
    ): Boolean = availableMenuScenarios(settings, offline, hasSentenceContext).isNotEmpty()
}
