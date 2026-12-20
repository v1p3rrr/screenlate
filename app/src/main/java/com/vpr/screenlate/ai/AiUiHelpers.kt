package com.vpr.screenlate.ai

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.vpr.screenlate.R
import com.vpr.screenlate.core.ai.AiAnswerLanguage
import com.vpr.screenlate.core.ai.AiError
import com.vpr.screenlate.core.ai.AiPresetGroup
import com.vpr.screenlate.core.ai.AiScenario
import com.vpr.screenlate.core.ai.BuiltInScenarioKind
import com.vpr.screenlate.core.translate.TranslationLanguages
import java.util.Locale

/**
 * Inserts [token] into [value] at the current selection/cursor range, replacing selected text if any,
 * and positions the caret immediately after the inserted token.
 */
fun insertTemplateVariable(value: TextFieldValue, token: String): TextFieldValue {
    val text = value.text
    val start = value.selection.min.coerceIn(0, text.length)
    val end = value.selection.max.coerceIn(0, text.length)
    val updated = buildString(text.length - (end - start) + token.length) {
        append(text, 0, start)
        append(token)
        append(text, end, text.length)
    }
    val cursor = start + token.length
    return value.copy(text = updated, selection = TextRange(cursor))
}

@StringRes
fun builtInScenarioTitleRes(kind: BuiltInScenarioKind): Int = when (kind) {
    BuiltInScenarioKind.TRANSLATE -> R.string.ai_scenario_translate
    BuiltInScenarioKind.WORD_CONTEXT -> R.string.ai_scenario_word_context
    BuiltInScenarioKind.SENTENCE_BREAKDOWN -> R.string.ai_scenario_sentence_breakdown
}

fun scenarioDisplayTitle(context: Context, scenario: AiScenario): String =
    scenario.builtInKind?.let { context.getString(builtInScenarioTitleRes(it)) }
        ?: scenario.customTitle

@StringRes
fun presetGroupTitleRes(group: AiPresetGroup): Int = when (group) {
    AiPresetGroup.POPULAR -> R.string.ai_preset_group_popular
    AiPresetGroup.AGGREGATORS -> R.string.ai_preset_group_aggregators
    AiPresetGroup.LOCAL -> R.string.ai_preset_group_local
    AiPresetGroup.CUSTOM -> R.string.ai_preset_group_custom
}

/** Resolves the English or user-supplied language name substituted into `{answer_language}`. */
fun resolveAnswerLanguageName(language: AiAnswerLanguage, locale: Locale = Locale.getDefault()): String = when (language) {
    AiAnswerLanguage.Interface ->
        TranslationLanguages.of(locale.toLanguageTag())?.englishName
            ?: TranslationLanguages.of(locale.language)?.englishName
            ?: locale.getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
    is AiAnswerLanguage.Tag ->
        TranslationLanguages.of(language.bcp47)?.englishName
            ?: Locale.forLanguageTag(language.bcp47).getDisplayName(Locale.ENGLISH).ifBlank { language.bcp47 }
    is AiAnswerLanguage.Custom -> language.name
}

/** Human-readable label shown in the Answer language settings row. */
fun answerLanguageDisplayLabel(
    context: Context,
    language: AiAnswerLanguage,
    locale: Locale = Locale.getDefault(),
): String = when (language) {
    AiAnswerLanguage.Interface -> {
        val interfaceName = TranslationLanguages.of(locale.toLanguageTag())?.displayName(locale)
            ?: TranslationLanguages.of(locale.language)?.displayName(locale)
            ?: locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        context.getString(R.string.ai_answer_language_interface, interfaceName)
    }
    is AiAnswerLanguage.Tag ->
        TranslationLanguages.of(language.bcp47)?.displayName(locale)
            ?: Locale.forLanguageTag(language.bcp47).getDisplayName(locale)
                .replaceFirstChar { it.titlecase(locale) }
                .ifBlank { language.bcp47 }
    is AiAnswerLanguage.Custom -> language.name
}

fun aiErrorMessage(context: Context, error: AiError): String = when (error) {
    AiError.Offline -> context.getString(R.string.ai_error_offline)
    AiError.NotConfigured -> context.getString(R.string.ai_error_not_configured)
    AiError.LocalNetworkPermissionMissing -> context.getString(R.string.ai_error_local_network)
    AiError.InvalidEndpoint -> context.getString(R.string.ai_error_invalid_endpoint)
    is AiError.AuthFailed -> context.getString(R.string.ai_error_auth, error.statusCode)
    is AiError.ModelOrEndpointNotFound -> context.getString(R.string.ai_error_not_found, error.statusCode)
    is AiError.RateLimited -> context.getString(R.string.ai_error_rate_limited, error.statusCode)
    is AiError.ServerError -> context.getString(R.string.ai_error_server, error.statusCode)
    is AiError.HttpError -> context.getString(R.string.ai_error_http, error.statusCode)
    AiError.TlsError -> context.getString(R.string.ai_error_tls)
    AiError.Timeout -> context.getString(R.string.ai_error_timeout)
    AiError.NetworkError -> context.getString(R.string.ai_error_network)
    AiError.EmptyResponse -> context.getString(R.string.ai_error_empty)
    AiError.MalformedResponse -> context.getString(R.string.ai_error_malformed)
    AiError.Cancelled -> context.getString(R.string.ai_error_cancelled)
}
