package com.vpr.screenlate.core.ai

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized availability policy for AI actions in the popup and translation cascade.
 * Supports API profiles as well as external-app, share-sheet, and copy-prompt targets.
 */
@Singleton
class AiAvailability @Inject constructor() {
    /**
     * Whether AI sentence translation is ready for automatic/Anki/in-popup translation.
     * Strictly requires an online configured API profile — external handoff targets never enter
     * the translation cascade or Anki auto-translation.
     */
    fun isAiTranslationAvailable(settings: AiSettings, offline: Boolean): Boolean {
        if (offline) return false
        return settings.resolveProfile(settings.translationScenario.target)?.isConfigured == true
    }

    /**
     * Enabled popup AI menu scenarios applicable to the current lookup context.
     * Hides `{sentence}`-dependent scenarios when no surrounding sentence context exists.
     * Includes the built-in translation scenario only when it resolves to an external handoff
     * target (since API translation lives on the popup translation button).
     */
    fun availableMenuScenarios(
        settings: AiSettings,
        offline: Boolean,
        hasSentenceContext: Boolean,
    ): List<AiScenario> {
        val candidates = buildList {
            val translate = settings.translationScenario
            if (settings.isExternalTarget(translate.target)) {
                add(translate)
            }
            addAll(settings.menuScenarios)
        }
        return candidates.filter { scenario ->
            scenario.enabled &&
                settings.isTargetReady(scenario.target, offline) &&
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
