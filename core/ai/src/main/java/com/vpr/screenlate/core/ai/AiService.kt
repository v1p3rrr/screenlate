package com.vpr.screenlate.core.ai

import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * Single outbound gateway for all AI requests in Screenlate.
 *
 * Enforces:
 * - Forced Offline Mode check before touching sockets.
 * - Local network permission check before opening LAN sockets.
 * - Zero automatic retries (`retryOnConnectionFailure(false)` and single adapter invocation).
 * - In-memory response caching (1 h TTL, 50 entries / 512 KiB cap) and in-flight coalescing
 *   so concurrent popup and Anki callers share a single HTTP call even under different timeouts.
 * - Strictly redacted logging (never logs API keys, prompts, or replies).
 */
class AiService(
    private val settingsRepository: AiSettingsRepository,
    private val secretStore: AiSecretStore,
    private val isOffline: suspend () -> Boolean,
    private val baseOkHttpClient: OkHttpClient,
    private val isLocalNetworkPermissionMissing: (String) -> Boolean,
    private val cache: AiResponseCache = AiResponseCache(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : AiActionDispatcher {

    private class SharedCall(
        val profileId: String,
        val generation: AiResponseCache.GenerationToken,
        val deferred: CompletableDeferred<AiOutcome>,
        val waiters: AtomicInteger,
        @Volatile var job: Job? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val inFlightLock = Any()
    private val inFlight = HashMap<AiResponseCache.CacheKey, SharedCall>()

    override suspend fun dispatch(
        scenario: AiScenario,
        context: AiPromptContext,
        forceRefresh: Boolean,
        timeoutOverrideSeconds: Int?,
    ): AiDispatchOutcome {
        val settings = settingsRepository.current()
        val effective = settings.effectiveTarget(scenario.target)
        return when (effective) {
            is AiTargetRef.ExternalApp -> {
                val app = settings.resolveExternalApp(effective)
                    ?.takeIf { it.isConfigured }
                    ?: return AiDispatchOutcome.InPopup(AiOutcome.Failure(AiError.NotConfigured))
                val rendered = AiPromptRenderer.render(scenario, context)
                AiDispatchOutcome.Handoff(
                    target = effective,
                    externalApp = app,
                    promptText = rendered.externalText,
                )
            }
            AiTargetRef.ShareSheet, AiTargetRef.CopyPrompt -> {
                val rendered = AiPromptRenderer.render(scenario, context)
                AiDispatchOutcome.Handoff(
                    target = effective,
                    externalApp = null,
                    promptText = rendered.externalText,
                )
            }
            AiTargetRef.Default, is AiTargetRef.ApiProfile -> AiDispatchOutcome.InPopup(
                execute(
                    scenario = scenario,
                    context = context,
                    forceRefresh = forceRefresh,
                    timeoutOverrideSeconds = timeoutOverrideSeconds,
                ),
            )
        }
    }

    suspend fun execute(
        scenario: AiScenario,
        context: AiPromptContext,
        forceRefresh: Boolean = false,
        timeoutOverrideSeconds: Int? = null,
    ): AiOutcome {
        if (isOffline()) {
            return AiOutcome.Failure(AiError.Offline)
        }
        val settings = settingsRepository.current()
        val profile = settings.resolveProfile(scenario.target)
            ?.takeIf { it.isConfigured }
            ?: return AiOutcome.Failure(AiError.NotConfigured)

        val normalizedUrl = AiHttpPolicy.normalizeBaseUrl(profile.baseUrl)
            ?: return AiOutcome.Failure(AiError.InvalidEndpoint)

        if (isLocalNetworkPermissionMissing(profile.baseUrl)) {
            return AiOutcome.Failure(AiError.LocalNetworkPermissionMissing)
        }

        val renderedPrompt = AiPromptRenderer.render(scenario, context)
        val cacheKey = AiResponseCache.createKey(
            profile = profile,
            normalizedBaseUrl = normalizedUrl.toString(),
            prompt = renderedPrompt,
        )

        if (!forceRefresh) {
            cache.get(cacheKey)?.let { cached ->
                return cached
            }
        }

        val apiKey = withContext(ioDispatcher) { secretStore.getKey(profile.id) }
        val generation = cache.captureGeneration(profile.id)

        return executeCoalesced(
            cacheKey = cacheKey,
            profile = profile,
            apiKey = apiKey,
            prompt = renderedPrompt,
            callerTimeoutSeconds = timeoutOverrideSeconds,
            generation = generation,
            forceRefresh = forceRefresh,
        )
    }

    /**
     * Sends a short neutral test prompt through the configured wire adapter without reading or
     * writing the popup response cache.
     */
    suspend fun testConnection(
        profile: AiProfile,
        apiKey: String?,
    ): AiConnectionTestResult {
        val startedAt = clock()
        if (isOffline()) {
            return AiConnectionTestResult.Failure(AiError.Offline, elapsedMs = 0L)
        }
        if (!profile.isConfigured || AiHttpPolicy.normalizeBaseUrl(profile.baseUrl) == null) {
            return AiConnectionTestResult.Failure(AiError.InvalidEndpoint, elapsedMs = 0L)
        }
        if (isLocalNetworkPermissionMissing(profile.baseUrl)) {
            return AiConnectionTestResult.Failure(AiError.LocalNetworkPermissionMissing, elapsedMs = 0L)
        }

        val testPrompt = RenderedPrompt(
            systemPrompt = null,
            userPrompt = TEST_PROMPT,
            combinedText = TEST_PROMPT,
        )
        val outcome = runAdapterOnce(
            profile = profile,
            apiKey = apiKey?.trim()?.takeIf { it.isNotEmpty() },
            prompt = testPrompt,
            timeoutSeconds = profile.timeoutSeconds,
            maxTokensOverride = TEST_MAX_TOKENS,
        )
        val elapsed = (clock() - startedAt).coerceAtLeast(0L)
        return when (outcome) {
            is AiOutcome.Success -> AiConnectionTestResult.Success(
                elapsedMs = elapsed,
                profileName = profile.name,
                modelId = profile.modelId,
            )
            is AiOutcome.Failure -> AiConnectionTestResult.Failure(
                error = outcome.error,
                elapsedMs = elapsed,
            )
        }
    }

    fun invalidateCache() {
        cache.invalidateAll()
        synchronized(inFlightLock) {
            inFlight.clear()
        }
    }

    fun invalidateProfileCache(profileId: String) {
        cache.invalidateProfile(profileId)
        synchronized(inFlightLock) {
            val iter = inFlight.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.profileId == profileId) {
                    iter.remove()
                }
            }
        }
    }

    private suspend fun executeCoalesced(
        cacheKey: AiResponseCache.CacheKey,
        profile: AiProfile,
        apiKey: String?,
        prompt: RenderedPrompt,
        callerTimeoutSeconds: Int?,
        generation: AiResponseCache.GenerationToken,
        forceRefresh: Boolean,
    ): AiOutcome {
        val (shared, startedNew) = synchronized(inFlightLock) {
            val existing = inFlight[cacheKey]
            if (!forceRefresh && existing != null && !existing.deferred.isCompleted && existing.generation == generation) {
                existing.waiters.incrementAndGet()
                existing to false
            } else {
                val created = SharedCall(
                    profileId = profile.id,
                    generation = generation,
                    deferred = CompletableDeferred(),
                    waiters = AtomicInteger(1),
                )
                // Use the full profile timeout when starting a shared call so a shorter Anki waiter
                // can time out and fall back without aborting a concurrent popup request.
                val sharedTimeout = maxOf(profile.timeoutSeconds, callerTimeoutSeconds ?: profile.timeoutSeconds)
                created.job = scope.launch(start = CoroutineStart.LAZY) {
                    var outcome: AiOutcome = AiOutcome.Failure(AiError.NetworkError)
                    try {
                        outcome = runAdapterOnce(
                            profile = profile,
                            apiKey = apiKey,
                            prompt = prompt,
                            timeoutSeconds = sharedTimeout,
                        )
                    } catch (_: CancellationException) {
                        outcome = AiOutcome.Failure(AiError.Cancelled)
                    } catch (_: Throwable) {
                        outcome = AiOutcome.Failure(AiError.NetworkError)
                    } finally {
                        // Populate cache BEFORE removing from inFlight so no concurrent caller
                        // can observe a gap between inFlight removal and cache visibility.
                        // Only the still-current call for cacheKey may write to cache, preventing
                        // a detached or superseded call from overwriting a newer forceRefresh reply.
                        synchronized(inFlightLock) {
                            val isCurrent = inFlight[cacheKey] === created
                            if (isCurrent && outcome is AiOutcome.Success) {
                                cache.put(cacheKey, profile.id, outcome, generation)
                            }
                            if (isCurrent) {
                                inFlight.remove(cacheKey)
                            }
                        }
                        created.deferred.complete(outcome)
                    }
                }
                inFlight[cacheKey] = created
                created to true
            }
        }

        if (startedNew) {
            shared.job?.start()
        }

        try {
            return if (callerTimeoutSeconds != null) {
                withTimeoutOrNull(callerTimeoutSeconds * 1_000L) {
                    shared.deferred.await()
                } ?: AiOutcome.Failure(AiError.Timeout)
            } else {
                shared.deferred.await()
            }
        } finally {
            val remaining = shared.waiters.decrementAndGet()
            if (remaining <= 0 && !shared.deferred.isCompleted) {
                synchronized(inFlightLock) {
                    if (shared.waiters.get() <= 0) {
                        if (inFlight[cacheKey] === shared) {
                            inFlight.remove(cacheKey)
                        }
                        shared.job?.cancel()
                    }
                }
            }
        }
    }

    private suspend fun runAdapterOnce(
        profile: AiProfile,
        apiKey: String?,
        prompt: RenderedPrompt,
        timeoutSeconds: Int,
        maxTokensOverride: Int? = null,
    ): AiOutcome = withContext(ioDispatcher) {
        val startedAt = clock()
        val adapter: AiProviderAdapter = when (profile.wireFormat) {
            AiWireFormat.OPENAI_COMPAT -> OpenAiChatAdapter
            AiWireFormat.ANTHROPIC -> AnthropicMessagesAdapter
        }
        val client = AiHttpPolicy.buildClient(baseOkHttpClient, timeoutSeconds)
        val outcome = adapter.execute(
            client = client,
            request = AiAdapterRequest(
                profile = profile,
                apiKey = apiKey,
                prompt = prompt,
                timeoutSeconds = timeoutSeconds,
                maxTokensOverride = maxTokensOverride,
                isLocalNetworkPermissionMissing = isLocalNetworkPermissionMissing,
            ),
        )
        val elapsedMs = (clock() - startedAt).coerceAtLeast(0L)
        when (outcome) {
            is AiOutcome.Success -> Log.i(
                TAG,
                "AI request succeeded profile=${profile.id} wire=${profile.wireFormat.name} elapsedMs=$elapsedMs truncated=${outcome.truncated}",
            )
            is AiOutcome.Failure -> Log.w(
                TAG,
                "AI request failed profile=${profile.id} wire=${profile.wireFormat.name} elapsedMs=$elapsedMs error=${outcome.error::class.simpleName}",
            )
        }
        outcome
    }

    companion object {
        private const val TAG = "AiService"
        private const val TEST_PROMPT = "Say OK."
        private const val TEST_MAX_TOKENS = 16

        fun offlineCheck(appSettings: AppSettingsRepository): suspend () -> Boolean = {
            appSettings.offlineMode.first()
        }
    }
}
