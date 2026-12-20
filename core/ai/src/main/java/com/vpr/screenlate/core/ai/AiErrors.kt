package com.vpr.screenlate.core.ai

/** Classified failure reasons for AI inference and connection test calls. */
sealed interface AiError {
    data object Offline : AiError
    data object NotConfigured : AiError
    data object LocalNetworkPermissionMissing : AiError
    data object InvalidEndpoint : AiError
    data class AuthFailed(val statusCode: Int) : AiError
    data class ModelOrEndpointNotFound(val statusCode: Int) : AiError
    data class RateLimited(val statusCode: Int) : AiError
    data class ServerError(val statusCode: Int) : AiError
    data class HttpError(val statusCode: Int) : AiError
    data object TlsError : AiError
    data object Timeout : AiError
    data object NetworkError : AiError
    data object EmptyResponse : AiError
    data object MalformedResponse : AiError
    data object Cancelled : AiError
}

/** Result of executing an AI scenario. */
sealed interface AiOutcome {
    data class Success(
        val text: String,
        val truncated: Boolean,
        val fromCache: Boolean,
        val profileName: String,
        val modelId: String,
    ) : AiOutcome

    data class Failure(val error: AiError) : AiOutcome
}

/** Result of an explicit connection test from AI settings. */
sealed interface AiConnectionTestResult {
    data class Success(val elapsedMs: Long, val profileName: String, val modelId: String) : AiConnectionTestResult
    data class Failure(val error: AiError, val elapsedMs: Long) : AiConnectionTestResult
}
