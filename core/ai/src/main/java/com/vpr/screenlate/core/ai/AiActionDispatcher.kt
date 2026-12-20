package com.vpr.screenlate.core.ai

/** Result of dispatching a scenario through [AiActionDispatcher]. */
sealed interface AiDispatchOutcome {
    data class InPopup(val outcome: AiOutcome) : AiDispatchOutcome
}

/**
 * Seam between popup/UI scenario execution and transport delivery.
 * In v1 all targets execute via API calls and return [AiDispatchOutcome.InPopup]; future external
 * chat-app handoff can add another outcome variant without altering UI callers.
 */
interface AiActionDispatcher {
    suspend fun dispatch(
        scenario: AiScenario,
        context: AiPromptContext,
        forceRefresh: Boolean = false,
        timeoutOverrideSeconds: Int? = null,
    ): AiDispatchOutcome
}
