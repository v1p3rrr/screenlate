package com.vpr.screenlate.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AiResponseCacheTest {

    private var nowMs = 1_000L

    private fun profile(
        id: String = "p1",
        name: String = "Profile A",
        modelId: String = "gpt-4o-mini",
    ) = AiProfile(
        id = id,
        name = name,
        presetId = AiProviderPreset.OPENAI.id,
        wireFormat = AiWireFormat.OPENAI_COMPAT,
        baseUrl = "https://api.openai.com/v1",
        modelId = modelId,
    )

    private fun success(text: String) = AiOutcome.Success(
        text = text,
        truncated = false,
        fromCache = false,
        profileName = "Profile A",
        modelId = "gpt-4o-mini",
    )

    @Test
    fun displayNameChangePreservesCacheHitWhileModelOrPromptChangeMisses() {
        val cache = AiResponseCache(clock = { nowMs })
        val prompt = RenderedPrompt("Sys", "User", "Sys\n\nUser")
        val p1 = profile(name = "Original Name")
        val p1Renamed = profile(name = "Renamed Display Name")
        val p1DifferentModel = profile(modelId = "gpt-4.1-mini")

        val keyOriginal = AiResponseCache.createKey(p1, "https://api.openai.com/v1", prompt)
        val keyRenamed = AiResponseCache.createKey(p1Renamed, "https://api.openai.com/v1", prompt)
        val keyOtherModel = AiResponseCache.createKey(p1DifferentModel, "https://api.openai.com/v1", prompt)

        assertThat(keyOriginal).isEqualTo(keyRenamed)
        assertThat(keyOriginal).isNotEqualTo(keyOtherModel)

        val gen = cache.captureGeneration(p1.id)
        cache.put(keyOriginal, p1.id, success("Cached answer"), gen)

        val hit = cache.get(keyRenamed)
        assertThat(hit).isNotNull()
        assertThat(hit!!.fromCache).isTrue()
        assertThat(hit.text).isEqualTo("Cached answer")
        assertThat(cache.get(keyOtherModel)).isNull()
    }

    @Test
    fun entryExpiresAfterOneHourTtl() {
        val cache = AiResponseCache(clock = { nowMs })
        val key = AiResponseCache.CacheKey("k1")
        val gen = cache.captureGeneration("p1")
        cache.put(key, "p1", success("Fresh"), gen)

        nowMs += AiResponseCache.DEFAULT_TTL_MS - 1L
        assertThat(cache.get(key)?.text).isEqualTo("Fresh")

        nowMs += 1L
        assertThat(cache.get(key)).isNull()
    }

    @Test
    fun evictsLeastRecentlyUsedEntriesAtEntryAndByteCaps() {
        val cache = AiResponseCache(maxEntries = 3, maxBytes = 20, clock = { nowMs })
        val gen = cache.captureGeneration("p1")

        cache.put(AiResponseCache.CacheKey("k1"), "p1", success("123456"), gen) // 6 bytes
        cache.put(AiResponseCache.CacheKey("k2"), "p1", success("abcdef"), gen) // 12 bytes
        cache.put(AiResponseCache.CacheKey("k3"), "p1", success("ghijkl"), gen) // 18 bytes
        // Touch k1 so k2 becomes least recently used.
        assertThat(cache.get(AiResponseCache.CacheKey("k1"))).isNotNull()

        // Adding 6 more bytes exceeds both maxEntries (3) and maxBytes (20) -> k2 evicted.
        cache.put(AiResponseCache.CacheKey("k4"), "p1", success("mnopqr"), gen)
        assertThat(cache.get(AiResponseCache.CacheKey("k2"))).isNull()
        assertThat(cache.get(AiResponseCache.CacheKey("k1"))).isNotNull()
        assertThat(cache.get(AiResponseCache.CacheKey("k3"))).isNotNull()
        assertThat(cache.get(AiResponseCache.CacheKey("k4"))).isNotNull()
        assertThat(cache.byteSize()).isAtMost(20)
        assertThat(cache.size()).isAtMost(3)
    }

    @Test
    fun generationInvalidationPreventsStaleInFlightWriteFromRepopulatingCache() {
        val cache = AiResponseCache(clock = { nowMs })
        val key = AiResponseCache.CacheKey("k1")
        val genBeforeDelete = cache.captureGeneration("p1")

        cache.invalidateProfile("p1")
        val storedAfterProfileInvalidation = cache.put(key, "p1", success("Stale"), genBeforeDelete)
        assertThat(storedAfterProfileInvalidation).isFalse()
        assertThat(cache.get(key)).isNull()

        val genBeforeReset = cache.captureGeneration("p1")
        cache.invalidateAll()
        val storedAfterGlobalInvalidation = cache.put(key, "p1", success("Stale"), genBeforeReset)
        assertThat(storedAfterGlobalInvalidation).isFalse()
        assertThat(cache.get(key)).isNull()
    }
}
