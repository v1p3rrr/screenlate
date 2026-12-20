package com.vpr.screenlate.core.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Wire protocol used to encode requests and decode replies for an AI connection profile. */
@Serializable
enum class AiWireFormat {
    OPENAI_COMPAT,
    ANTHROPIC,
}

/** Grouping for built-in provider presets in the connection editor picker. */
enum class AiPresetGroup {
    POPULAR,
    AGGREGATORS,
    LOCAL,
    CUSTOM,
}

/**
 * Starter presets for AI providers. Presets only pre-fill editable connection fields; users can freely
 * modify the base URL, model ID, wire format, and optional parameters.
 */
enum class AiProviderPreset(
    val id: String,
    val label: String,
    val group: AiPresetGroup,
    val wireFormat: AiWireFormat,
    val defaultBaseUrl: String,
    val exampleModelId: String,
    val authRequired: Boolean,
    val defaultTimeoutSec: Int = AiProfile.DEFAULT_TIMEOUT_SECONDS,
) {
    OPENAI(
        id = "openai",
        label = "OpenAI",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.openai.com/v1",
        exampleModelId = "gpt-4o-mini",
        authRequired = true,
    ),
    ANTHROPIC(
        id = "anthropic",
        label = "Anthropic (Claude)",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.ANTHROPIC,
        defaultBaseUrl = "https://api.anthropic.com",
        exampleModelId = "claude-haiku-4-5",
        authRequired = true,
    ),
    GEMINI(
        id = "gemini",
        label = "Google Gemini",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        exampleModelId = "gemini-2.5-flash",
        authRequired = true,
    ),
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.deepseek.com/v1",
        exampleModelId = "deepseek-chat",
        authRequired = true,
    ),
    XAI(
        id = "xai",
        label = "xAI (Grok)",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.x.ai/v1",
        exampleModelId = "grok-3-mini",
        authRequired = true,
    ),
    QWEN(
        id = "qwen",
        label = "Qwen (DashScope)",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
        exampleModelId = "qwen-plus",
        authRequired = true,
    ),
    GLM(
        id = "glm",
        label = "GLM (Z.ai)",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.z.ai/api/paas/v4",
        exampleModelId = "glm-4.5-air",
        authRequired = true,
    ),
    KIMI(
        id = "kimi",
        label = "Kimi (Moonshot)",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.moonshot.ai/v1",
        exampleModelId = "moonshot-v1-8k",
        authRequired = true,
    ),
    MISTRAL(
        id = "mistral",
        label = "Mistral",
        group = AiPresetGroup.POPULAR,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.mistral.ai/v1",
        exampleModelId = "mistral-small-latest",
        authRequired = true,
    ),
    OPENROUTER(
        id = "openrouter",
        label = "OpenRouter",
        group = AiPresetGroup.AGGREGATORS,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        exampleModelId = "openai/gpt-4o-mini",
        authRequired = true,
    ),
    GROQ(
        id = "groq",
        label = "Groq",
        group = AiPresetGroup.AGGREGATORS,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        exampleModelId = "llama-3.3-70b-versatile",
        authRequired = true,
    ),
    OLLAMA(
        id = "ollama",
        label = "Ollama",
        group = AiPresetGroup.LOCAL,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
        exampleModelId = "llama3.2",
        authRequired = false,
    ),
    LM_STUDIO(
        id = "lmstudio",
        label = "LM Studio",
        group = AiPresetGroup.LOCAL,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "http://127.0.0.1:1234/v1",
        exampleModelId = "local-model",
        authRequired = false,
    ),
    CUSTOM_OPENAI(
        id = "custom_openai",
        label = "Custom (OpenAI-compatible)",
        group = AiPresetGroup.CUSTOM,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        defaultBaseUrl = "",
        exampleModelId = "",
        authRequired = false,
    ),
    CUSTOM_ANTHROPIC(
        id = "custom_anthropic",
        label = "Custom (Anthropic-compatible)",
        group = AiPresetGroup.CUSTOM,
        wireFormat = AiWireFormat.ANTHROPIC,
        defaultBaseUrl = "",
        exampleModelId = "",
        authRequired = false,
    ),
    ;

    companion object {
        fun byId(id: String?): AiProviderPreset? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Saved AI connection configuration. Never stores API keys; secrets live exclusively in [AiSecretStore].
 */
@Serializable
data class AiProfile(
    val id: String,
    val name: String,
    val presetId: String = AiProviderPreset.OPENAI.id,
    val wireFormat: AiWireFormat = AiWireFormat.OPENAI_COMPAT,
    val baseUrl: String,
    val modelId: String,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val maxTokens: Int? = null,
    val temperature: Double? = null,
) {
    /** Whether the profile has the minimum endpoint and model fields required to send a request. */
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && modelId.isNotBlank()

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 30
        const val MIN_TIMEOUT_SECONDS = 5
        const val MAX_TIMEOUT_SECONDS = 300
        const val MIN_MAX_TOKENS = 1
        const val MAX_MAX_TOKENS = 128_000
        const val MIN_TEMPERATURE = 0.0
        const val MAX_TEMPERATURE = 2.0
    }
}

/** How a rendered prompt is handed off to a user-selected installed Android app. */
@Serializable
enum class AiExternalDeliveryMode {
    /** Try `ACTION_PROCESS_TEXT`, then `ACTION_SEND`, then copy prompt + open app. */
    AUTO,

    /** Send via `ACTION_PROCESS_TEXT` (`text/plain`). */
    PROCESS_TEXT,

    /** Send via `ACTION_SEND` (`text/plain`). */
    SEND,

    /** Copy prompt to clipboard and launch the app's main activity. */
    COPY_AND_OPEN,
}

/** A user-selected installed Android app configured as an external AI prompt destination. */
@Serializable
data class AiExternalApp(
    val id: String,
    val packageName: String,
    val label: String,
    val delivery: AiExternalDeliveryMode = AiExternalDeliveryMode.AUTO,
) {
    val isConfigured: Boolean
        get() = packageName.isNotBlank()
}

/**
 * Execution target bound to an [AiScenario] or selected as the global default destination.
 */
@Serializable
sealed interface AiTargetRef {
    @Serializable
    @SerialName("default")
    data object Default : AiTargetRef

    @Serializable
    @SerialName("api_profile")
    data class ApiProfile(val profileId: String) : AiTargetRef

    @Serializable
    @SerialName("external_app")
    data class ExternalApp(val appId: String) : AiTargetRef

    @Serializable
    @SerialName("share_sheet")
    data object ShareSheet : AiTargetRef

    @Serializable
    @SerialName("copy_prompt")
    data object CopyPrompt : AiTargetRef
}

/** Built-in scenario identifiers with fixed localized titles and resettable English prompt templates. */
@Serializable
enum class BuiltInScenarioKind(val scenarioId: String) {
    TRANSLATE("builtin_translate"),
    WORD_CONTEXT("builtin_word_context"),
    SENTENCE_BREAKDOWN("builtin_sentence_breakdown"),
}

/** A built-in or user-created AI prompt scenario. */
@Serializable
data class AiScenario(
    val id: String,
    val builtInKind: BuiltInScenarioKind? = null,
    val customTitle: String = "",
    val systemPrompt: String,
    val userPrompt: String,
    val enabled: Boolean = true,
    val target: AiTargetRef = AiTargetRef.Default,
) {
    val isBuiltIn: Boolean get() = builtInKind != null

    /** Sentence translation uses the popup translation button rather than the AI scenario menu. */
    val isPopupMenuScenario: Boolean get() = builtInKind != BuiltInScenarioKind.TRANSLATE
}

/** Answer language preference for non-translation AI scenarios (`{answer_language}`). */
@Serializable
sealed interface AiAnswerLanguage {
    @Serializable
    @SerialName("interface")
    data object Interface : AiAnswerLanguage

    @Serializable
    @SerialName("tag")
    data class Tag(val bcp47: String) : AiAnswerLanguage

    @Serializable
    @SerialName("custom")
    data class Custom(val name: String) : AiAnswerLanguage
}

/** Persisted AI configuration (excluding API keys, which live in [AiSecretStore]). */
data class AiSettings(
    val profiles: List<AiProfile> = emptyList(),
    val activeProfileId: String? = null,
    val externalApps: List<AiExternalApp> = emptyList(),
    val defaultTarget: AiTargetRef = AiTargetRef.Default,
    val answerLanguage: AiAnswerLanguage = AiAnswerLanguage.Interface,
    val scenarios: List<AiScenario> = AiBuiltInPrompts.defaultScenarios(),
    val translationByDefault: Boolean = false,
    val ankiAutoTranslate: Boolean = false,
    val ankiTimeoutSeconds: Int = DEFAULT_ANKI_TIMEOUT_SECONDS,
) {
    /** Globally active API profile, or null when no API profiles exist. */
    val activeProfile: AiProfile?
        get() = activeProfileId?.let { id -> profiles.firstOrNull { it.id == id } } ?: profiles.firstOrNull()

    /** Whether at least one saved API profile has a usable base URL and model ID. */
    val hasConfiguredProfile: Boolean
        get() = profiles.any { it.isConfigured }

    /** The built-in sentence translation scenario. */
    val translationScenario: AiScenario
        get() = scenarios.firstOrNull { it.builtInKind == BuiltInScenarioKind.TRANSLATE }
            ?: AiBuiltInPrompts.defaultScenario(BuiltInScenarioKind.TRANSLATE)

    /** Scenarios shown in the popup AI menu (excludes sentence translation unless bound externally). */
    val menuScenarios: List<AiScenario>
        get() = scenarios.filter { it.isPopupMenuScenario }

    /**
     * Resolves the concrete target for [target], expanding [AiTargetRef.Default] to [defaultTarget]
     * (or to [activeProfile] for backward compatibility with profile-only settings).
     */
    fun effectiveTarget(target: AiTargetRef): AiTargetRef {
        val chosen = if (target == AiTargetRef.Default) defaultTarget else target
        return if (chosen == AiTargetRef.Default) {
            activeProfile?.let { AiTargetRef.ApiProfile(it.id) } ?: AiTargetRef.Default
        } else {
            chosen
        }
    }

    /** True when [target] resolves to a non-API handoff target (external app, share sheet, or copy). */
    fun isExternalTarget(target: AiTargetRef): Boolean = when (effectiveTarget(target)) {
        is AiTargetRef.ExternalApp, AiTargetRef.ShareSheet, AiTargetRef.CopyPrompt -> true
        AiTargetRef.Default, is AiTargetRef.ApiProfile -> false
    }

    /**
     * Resolves the API profile bound to [target], or null when [target] resolves to an external
     * handoff or unconfigured destination. Never falls back across different API profiles.
     */
    fun resolveProfile(target: AiTargetRef): AiProfile? = when (val effective = effectiveTarget(target)) {
        is AiTargetRef.ApiProfile -> profiles.firstOrNull { it.id == effective.profileId }
        else -> null
    }

    /** Resolves the saved external app bound to [target], or null for other targets. */
    fun resolveExternalApp(target: AiTargetRef): AiExternalApp? = when (val effective = effectiveTarget(target)) {
        is AiTargetRef.ExternalApp -> externalApps.firstOrNull { it.id == effective.appId }
        else -> null
    }

    /**
     * Whether [target] can execute right now. API profiles require `!offline` and configured fields;
     * local handoff targets (external apps, share sheet, copy prompt) do not use Screenlate's network.
     */
    fun isTargetReady(target: AiTargetRef, offline: Boolean): Boolean = when (val effective = effectiveTarget(target)) {
        is AiTargetRef.ApiProfile -> !offline && profiles.firstOrNull { it.id == effective.profileId }?.isConfigured == true
        is AiTargetRef.ExternalApp -> externalApps.any { it.id == effective.appId && it.isConfigured }
        AiTargetRef.ShareSheet -> true
        AiTargetRef.CopyPrompt -> true
        AiTargetRef.Default -> false
    }

    companion object {
        const val DEFAULT_ANKI_TIMEOUT_SECONDS = 15
        const val MIN_ANKI_TIMEOUT_SECONDS = 3
        const val MAX_ANKI_TIMEOUT_SECONDS = 60
    }
}
