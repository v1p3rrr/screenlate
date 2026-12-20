package com.vpr.screenlate.core.ai

/** Result of dispatching a scenario through [AiActionDispatcher]. */
sealed interface AiDispatchOutcome {
    /** Result produced by an API profile and rendered inside the popup AI panel. */
    data class InPopup(val outcome: AiOutcome) : AiDispatchOutcome

    /** Rendered prompt ready for external app launch, system share sheet, or clipboard copy. */
    data class Handoff(
        val target: AiTargetRef,
        val externalApp: AiExternalApp?,
        val promptText: String,
    ) : AiDispatchOutcome
}

/**
 * Seam between popup/UI scenario execution and transport delivery (API calls or external handoff).
 */
interface AiActionDispatcher {
    suspend fun dispatch(
        scenario: AiScenario,
        context: AiPromptContext,
        forceRefresh: Boolean = false,
        timeoutOverrideSeconds: Int? = null,
    ): AiDispatchOutcome
}
