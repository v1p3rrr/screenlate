package com.vpr.screenlate.core.ai

import java.security.MessageDigest

/**
 * Process-lifetime, memory-only LRU cache with 1-hour TTL, entry and byte caps, and generation-guarded
 * writes so in-flight requests cannot repopulate entries after profile deletion, key change, or reset.
 */
class AiResponseCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class CacheKey(val hash: String)

    data class GenerationToken(val global: Long, val profile: Long)

    private data class CacheEntry(
        val profileId: String,
        val result: AiOutcome.Success,
        val expiresAtMs: Long,
        val byteSize: Int,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<CacheKey, CacheEntry>(16, 0.75f, true)
    private var totalBytes = 0
    private var globalGeneration = 0L
    private val profileGenerations = HashMap<String, Long>()

    fun captureGeneration(profileId: String): GenerationToken = synchronized(lock) {
        GenerationToken(
            global = globalGeneration,
            profile = profileGenerations[profileId] ?: 0L,
        )
    }

    fun get(key: CacheKey): AiOutcome.Success? = synchronized(lock) {
        val now = clock()
        val entry = entries[key] ?: return null
        if (now >= entry.expiresAtMs) {
            removeEntryLocked(key)
            return null
        }
        entry.result.copy(fromCache = true)
    }

    /**
     * Stores [result] under [key] only if [capturedGeneration] still matches the current generation
     * for [profileId] and the single entry fits within [maxBytes].
     */
    fun put(
        key: CacheKey,
        profileId: String,
        result: AiOutcome.Success,
        capturedGeneration: GenerationToken,
    ): Boolean = synchronized(lock) {
        val currentProfileGen = profileGenerations[profileId] ?: 0L
        if (capturedGeneration.global != globalGeneration || capturedGeneration.profile != currentProfileGen) {
            return false
        }
        val entryBytes = result.text.toByteArray(Charsets.UTF_8).size
        if (entryBytes > maxBytes) {
            return false
        }
        val now = clock()
        evictExpiredLocked(now)
        removeEntryLocked(key)
        entries[key] = CacheEntry(
            profileId = profileId,
            result = result.copy(fromCache = false),
            expiresAtMs = now + ttlMs,
            byteSize = entryBytes,
        )
        totalBytes += entryBytes
        evictOverflowLocked()
        true
    }

    fun invalidateProfile(profileId: String) = synchronized(lock) {
        profileGenerations[profileId] = (profileGenerations[profileId] ?: 0L) + 1L
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val next = iterator.next()
            if (next.value.profileId == profileId) {
                totalBytes -= next.value.byteSize
                iterator.remove()
            }
        }
    }

    fun invalidateAll() = synchronized(lock) {
        globalGeneration++
        entries.clear()
        totalBytes = 0
    }

    internal fun size(): Int = synchronized(lock) { entries.size }

    internal fun byteSize(): Int = synchronized(lock) { totalBytes }

    private fun removeEntryLocked(key: CacheKey) {
        val removed = entries.remove(key) ?: return
        totalBytes -= removed.byteSize
    }

    private fun evictExpiredLocked(now: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val next = iterator.next()
            if (now >= next.value.expiresAtMs) {
                totalBytes -= next.value.byteSize
                iterator.remove()
            }
        }
    }

    private fun evictOverflowLocked() {
        val iterator = entries.entries.iterator()
        while ((entries.size > maxEntries || totalBytes > maxBytes) && iterator.hasNext()) {
            val eldest = iterator.next()
            totalBytes -= eldest.value.byteSize
            iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 3_600_000L
        const val DEFAULT_MAX_ENTRIES: Int = 50
        const val DEFAULT_MAX_BYTES: Int = 512 * 1024

        /**
         * Computes a deterministic SHA-256 cache key excluding display name and plaintext API keys.
         */
        fun createKey(
            profile: AiProfile,
            normalizedBaseUrl: String,
            prompt: RenderedPrompt,
        ): CacheKey {
            val digest = MessageDigest.getInstance("SHA-256")
            fun updateField(value: String?) {
                val bytes = (value ?: "\u0000").toByteArray(Charsets.UTF_8)
                digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
                digest.update(':'.code.toByte())
                digest.update(bytes)
                digest.update('\n'.code.toByte())
            }
            updateField(profile.id)
            updateField(profile.wireFormat.name)
            updateField(normalizedBaseUrl)
            updateField(profile.modelId)
            updateField(profile.maxTokens?.toString())
            updateField(profile.temperature?.toString())
            updateField(prompt.systemPrompt)
            updateField(prompt.userPrompt)
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            return CacheKey(hex)
        }
    }
}
