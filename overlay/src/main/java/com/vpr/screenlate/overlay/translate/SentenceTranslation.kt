package com.vpr.screenlate.overlay.translate

import android.content.Context
import com.vpr.screenlate.core.ai.AiAvailability
import com.vpr.screenlate.core.ai.AiError
import com.vpr.screenlate.core.ai.AiOutcome
import com.vpr.screenlate.core.ai.AiPromptContext
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import com.vpr.screenlate.core.translate.SentenceTranslator
import com.vpr.screenlate.core.translate.TranslationError
import com.vpr.screenlate.core.translate.TranslationResult
import com.vpr.screenlate.core.translate.TranslationService
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.overlay.R
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Coordinates sentence translation for the popup translation button and Anki `{sentence-translation}`
 * across both the standard free-translator cascade and optional opt-in AI translation.
 *
 * Policy invariants (D11, D16):
 * - Free translators never fall back to AI.
 * - Automatic popup tap tries AI first only when `translationByDefault` is ON, falling back to
 *   enabled standard services on error or timeout.
 * - Explicit manual AI selection never falls back to standard services so real AI errors stay visible.
 * - Anki Add always reuses an already visible popup translation with zero network calls; otherwise
 *   it uses AI only when `ankiAutoTranslate` is ON (with configurable timeout, default 15 s) before
 *   falling back to standard services.
 */
@Singleton
class SentenceTranslation @Inject constructor(
    val translator: SentenceTranslator,
    val settings: TranslationSettingsRepository,
    private val appSettings: AppSettingsRepository,
    private val aiService: AiService,
    private val aiSettings: AiSettingsRepository,
    private val aiAvailability: AiAvailability,
) {
    /** Whether AI sentence translation is currently available (configured and online). */
    suspend fun isAiAvailable(): Boolean {
        val offline = isOffline()
        return aiAvailability.isAiTranslationAvailable(aiSettings.current(), offline)
    }

    /** Short model/profile detail shown for AI in the translation service menu. */
    suspend fun aiMenuDetail(): String? {
        val ai = aiSettings.current()
        val profile = ai.resolveProfile(ai.translationScenario.target) ?: return null
        return profile.name.ifBlank { profile.modelId }
    }

    /**
     * Outer Anki wait budget for `{sentence-translation}`: includes the configured Anki AI timeout
     * plus the standard fallback budget when AI auto-translation is enabled and available.
     */
    suspend fun ankiWaitTimeoutMs(): Long {
        val ai = aiSettings.current()
        val offline = isOffline()
        return if (ai.ankiAutoTranslate && aiAvailability.isAiTranslationAvailable(ai, offline)) {
            ai.ankiTimeoutSeconds * 1_000L + NOTE_WAIT_MS
        } else {
            NOTE_WAIT_MS
        }
    }

    /**
     * Resolves `{sentence-translation}` for an Anki note.
     *
     * 1. Reuses any visible popup translation in [session] immediately (0 network calls).
     * 2. If the user explicitly picked a standard service in [session], asks that service directly.
     * 3. If `ankiAutoTranslate` is enabled and AI is available, tries AI with `ankiTimeoutSeconds`
     *    (coalescing with any in-flight popup AI request) and falls back to standard services on failure/timeout.
     * 4. Otherwise asks standard services directly (0 AI calls).
     */
    suspend fun translateForAnki(
        sentence: String,
        language: Language,
        session: PopupTranslationSession? = null,
    ): String? = try {
        if (sentence.isBlank() || !settings.current().ankiField) {
            null
        } else {
            session?.getTranslation(sentence)?.takeIf { it.isNotBlank() }?.let { return it }

            val offline = isOffline()
            if (offline) return null

            val explicitChoice = session?.chosenService
            if (explicitChoice is TranslationChoice.Standard) {
                return (withTimeoutOrNull(NOTE_WAIT_MS) {
                    translator.translate(sentence, language, explicitChoice.service)
                } as? TranslationResult.Success)?.text
            }

            val ai = aiSettings.current()
            if (ai.ankiAutoTranslate && aiAvailability.isAiTranslationAvailable(ai, offline)) {
                val aiOutcome = runAiTranslation(
                    sentence = sentence,
                    language = language,
                    forceRefresh = false,
                    timeoutOverrideSeconds = ai.ankiTimeoutSeconds,
                )
                if (aiOutcome is AiOutcome.Success) {
                    return aiOutcome.text
                }
            }

            (withTimeoutOrNull(NOTE_WAIT_MS) {
                translator.translate(sentence, language, explicitService = null)
            } as? TranslationResult.Success)?.text
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Translation for a note failed", e.redacted())
        null
    }

    /** Compatibility wrapper for callers without a [PopupTranslationSession]. */
    suspend fun forNote(sentence: String, language: Language, explicitService: TranslationService? = null): String? {
        val session = explicitService?.let { svc ->
            PopupTranslationSession().apply { chosenService = TranslationChoice.Standard(svc) }
        }
        return translateForAnki(sentence, language, session)
    }

    internal sealed interface PopupTranslationOutcome {
        data object NoSentence : PopupTranslationOutcome
        data class StandardSuccess(val text: String, val service: TranslationService) : PopupTranslationOutcome
        data class StandardFailure(val failure: TranslationResult.Failure) : PopupTranslationOutcome
        data class AiSuccess(val outcome: AiOutcome.Success) : PopupTranslationOutcome
        data class AiFailure(val error: AiError) : PopupTranslationOutcome
    }

    internal suspend fun translateForPopupOutcome(
        sentence: String?,
        language: Language,
        explicitChoice: TranslationChoice? = null,
        forceRefresh: Boolean = false,
    ): PopupTranslationOutcome {
        if (sentence.isNullOrBlank()) return PopupTranslationOutcome.NoSentence
        return when (explicitChoice) {
            is TranslationChoice.Ai -> {
                when (val outcome = runAiTranslation(sentence, language, forceRefresh = forceRefresh, timeoutOverrideSeconds = null)) {
                    is AiOutcome.Success -> PopupTranslationOutcome.AiSuccess(outcome)
                    is AiOutcome.Failure -> PopupTranslationOutcome.AiFailure(outcome.error)
                }
            }
            is TranslationChoice.Standard -> {
                when (val result = translator.translate(sentence, language, explicitChoice.service)) {
                    is TranslationResult.Success -> PopupTranslationOutcome.StandardSuccess(result.text, result.service)
                    is TranslationResult.Failure -> PopupTranslationOutcome.StandardFailure(result)
                }
            }
            null -> {
                val ai = aiSettings.current()
                val offline = isOffline()
                if (ai.translationByDefault && aiAvailability.isAiTranslationAvailable(ai, offline)) {
                    when (val outcome = runAiTranslation(sentence, language, forceRefresh = forceRefresh, timeoutOverrideSeconds = null)) {
                        is AiOutcome.Success -> PopupTranslationOutcome.AiSuccess(outcome)
                        is AiOutcome.Failure -> {
                            if (outcome.error == AiError.Cancelled) {
                                PopupTranslationOutcome.AiFailure(outcome.error)
                            } else {
                                when (val fallback = translator.translate(sentence, language)) {
                                    is TranslationResult.Success -> PopupTranslationOutcome.StandardSuccess(fallback.text, fallback.service)
                                    is TranslationResult.Failure -> PopupTranslationOutcome.StandardFailure(fallback)
                                }
                            }
                        }
                    }
                } else {
                    when (val result = translator.translate(sentence, language)) {
                        is TranslationResult.Success -> PopupTranslationOutcome.StandardSuccess(result.text, result.service)
                        is TranslationResult.Failure -> PopupTranslationOutcome.StandardFailure(result)
                    }
                }
            }
        }
    }

    /**
     * Resolves a sentence translation for the popup `#translation` block.
     * Returns `{text, service, sentence, isAi?, truncated?}` or `{error}`.
     */
    suspend fun translateForPopup(
        context: Context,
        sentence: String?,
        language: Language,
        explicitChoice: TranslationChoice? = null,
        forceRefresh: Boolean = false,
    ): JsonObject = try {
        when (val outcome = translateForPopupOutcome(sentence, language, explicitChoice, forceRefresh)) {
            PopupTranslationOutcome.NoSentence -> errorAnswer(context.getString(R.string.translation_no_sentence))
            is PopupTranslationOutcome.StandardSuccess -> buildJsonObject {
                put("text", outcome.text)
                put("service", outcome.service.label)
                put("sentence", sentence.orEmpty())
                put("isAi", false)
            }
            is PopupTranslationOutcome.StandardFailure -> errorAnswer(failureText(context, outcome.failure))
            is PopupTranslationOutcome.AiSuccess -> aiSuccessAnswer(context, sentence.orEmpty(), outcome.outcome)
            is PopupTranslationOutcome.AiFailure -> errorAnswer(aiErrorText(context, outcome.error))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Translation for the popup failed", e.redacted())
        errorAnswer(context.getString(R.string.translation_failed_other))
    }

    /** Compatibility wrapper matching previous signature. */
    suspend fun forPopup(
        context: Context,
        sentence: String?,
        language: Language,
        explicitService: TranslationService? = null,
    ): JsonObject = translateForPopup(
        context = context,
        sentence = sentence,
        language = language,
        explicitChoice = explicitService?.let { TranslationChoice.Standard(it) },
        forceRefresh = false,
    )

    private suspend fun isOffline(): Boolean = appSettings.offlineMode.first()

    private suspend fun runAiTranslation(
        sentence: String,
        language: Language,
        forceRefresh: Boolean,
        timeoutOverrideSeconds: Int?,
    ): AiOutcome {
        val ai = aiSettings.current()
        val targetLanguage = translator.target(settings.current(), language)
        val promptContext = AiPromptContext(
            word = "",
            headword = null,
            reading = null,
            sentence = sentence,
            sourceLanguageName = language.support.nameIn(Locale.ENGLISH),
            answerLanguageName = targetLanguage.englishName,
            hasSentenceContext = true,
        )
        return aiService.execute(
            scenario = ai.translationScenario,
            context = promptContext,
            forceRefresh = forceRefresh,
            timeoutOverrideSeconds = timeoutOverrideSeconds,
        )
    }

    private fun aiSuccessAnswer(context: Context, sentence: String, outcome: AiOutcome.Success): JsonObject {
        val modelName = outcome.modelId.trim().ifEmpty { outcome.profileName.trim() }
        val badge = if (modelName.isNotEmpty()) {
            context.getString(R.string.translation_service_ai_model, modelName)
        } else {
            context.getString(R.string.translation_service_ai)
        }
        return buildJsonObject {
            put("text", outcome.text)
            put("service", badge)
            put("sentence", sentence)
            put("isAi", true)
            put("truncated", outcome.truncated)
            put("fromCache", outcome.fromCache)
        }
    }

    private fun standardResultToJson(
        context: Context,
        sentence: String,
        result: TranslationResult,
    ): JsonObject = when (result) {
        is TranslationResult.Success -> buildJsonObject {
            put("text", result.text)
            put("service", result.service.label)
            put("sentence", sentence)
            put("isAi", false)
        }
        is TranslationResult.Failure -> errorAnswer(failureText(context, result))
    }

    private fun errorAnswer(text: String): JsonObject = buildJsonObject { put("error", text) }

    companion object {
        private const val TAG = "SentenceTranslation"

        /** How long a note, once ready (after the crop editor), waits for standard translation before going in without one. */
        const val NOTE_WAIT_MS = 5_000L

        /** A line per service that failed, under a heading; or why no service was asked. */
        fun failureText(context: Context, failure: TranslationResult.Failure): String {
            if (failure.failures.isEmpty()) return context.getString(R.string.translation_none_enabled)
            val lines = failure.failures.map { context.getString(R.string.translation_service_error, it.service.label, errorText(context, it.error)) }
            return (listOf(context.getString(R.string.translation_failed)) + lines).joinToString("\n")
        }

        /** Why one standard service gave no translation. */
        fun errorText(context: Context, error: TranslationError): String = when (error.kind) {
            TranslationError.Kind.OFFLINE -> context.getString(R.string.translation_error_offline)
            TranslationError.Kind.OFFLINE_MODE -> context.getString(R.string.translation_error_offline_mode)
            TranslationError.Kind.TIMEOUT -> context.getString(R.string.translation_error_timeout)
            TranslationError.Kind.CERTIFICATE_DATE -> context.getString(R.string.translation_error_clock)
            TranslationError.Kind.SECURE_CONNECTION -> context.getString(R.string.translation_error_secure)
            TranslationError.Kind.NETWORK -> context.getString(R.string.translation_error_network)
            TranslationError.Kind.HTTP_STATUS -> context.getString(R.string.translation_error_http, error.code)
            TranslationError.Kind.LIMITED -> context.getString(R.string.translation_error_limited)
            TranslationError.Kind.CAPTCHA -> context.getString(R.string.translation_error_captcha)
            TranslationError.Kind.REJECTED -> context.getString(R.string.translation_error_rejected)
            TranslationError.Kind.UNSUPPORTED_LANGUAGE -> context.getString(R.string.translation_error_language)
            TranslationError.Kind.TOO_LONG -> context.getString(R.string.translation_error_too_long)
            TranslationError.Kind.BAD_ANSWER -> context.getString(R.string.translation_error_bad_answer)
            TranslationError.Kind.OTHER -> context.getString(R.string.translation_error_other)
        }

        /** Why an AI request failed in the overlay popup. */
        fun aiErrorText(context: Context, error: AiError): String = when (error) {
            AiError.Offline -> context.getString(R.string.overlay_ai_error_offline)
            AiError.NotConfigured -> context.getString(R.string.overlay_ai_error_not_configured)
            AiError.LocalNetworkPermissionMissing -> context.getString(R.string.overlay_ai_error_local_network)
            AiError.InvalidEndpoint -> context.getString(R.string.overlay_ai_error_invalid_endpoint)
            is AiError.AuthFailed -> context.getString(R.string.overlay_ai_error_auth, error.statusCode)
            is AiError.ModelOrEndpointNotFound -> context.getString(R.string.overlay_ai_error_not_found, error.statusCode)
            is AiError.RateLimited -> context.getString(R.string.overlay_ai_error_rate_limited, error.statusCode)
            is AiError.ServerError -> context.getString(R.string.overlay_ai_error_server, error.statusCode)
            is AiError.HttpError -> context.getString(R.string.overlay_ai_error_http, error.statusCode)
            AiError.TlsError -> context.getString(R.string.overlay_ai_error_tls)
            AiError.Timeout -> context.getString(R.string.overlay_ai_error_timeout)
            AiError.NetworkError -> context.getString(R.string.overlay_ai_error_network)
            AiError.EmptyResponse -> context.getString(R.string.overlay_ai_error_empty)
            AiError.MalformedResponse -> context.getString(R.string.overlay_ai_error_malformed)
            AiError.Cancelled -> context.getString(R.string.overlay_ai_error_cancelled)
        }
    }
}
