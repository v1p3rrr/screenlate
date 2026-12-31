package com.vpr.screenlate.core.anki.naminori

import javax.inject.Inject
import javax.inject.Singleton

/** Word status returned by `POST /api/v1/vocab/status`. */
data class NaminoriWordStatus(
    val card: Boolean,
    val cardId: String? = null,
    val deckName: String? = null,
    val state: String? = null,
    val elsewhereName: String? = null,
)

/**
 * In-memory LRU + TTL cache for Naminori word status lookups, plus transient error state
 * (`tokenInvalid`, `deckMissing`, and `429 Retry-After` backoff for background checks).
 */
@Singleton
class NaminoriStatusCache internal constructor(
    private val clock: () -> Long,
) {
    @Inject
    constructor() : this(System::currentTimeMillis)

    private data class CacheKey(val deckId: String?, val jp: String, val kana: String)
    private data class Entry(val status: NaminoriWordStatus, val cachedAtMs: Long)

    private val lock = Any()
    private var revision = 0L
    internal val generation: Long get() = synchronized(lock) { revision }
    private val entries = object : LinkedHashMap<CacheKey, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Entry>): Boolean =
            size > MAX_ENTRIES
    }

    @Volatile
    var tokenInvalid: Boolean = false
        private set

    @Volatile
    var deckMissing: Boolean = false
        private set

    @Volatile
    private var rateLimitUntilMs: Long = 0L

    fun get(deckId: String?, jp: String, kana: String): NaminoriWordStatus? = synchronized(lock) {
        val key = CacheKey(deckId, jp, kana)
        val entry = entries[key] ?: return null
        if (clock() - entry.cachedAtMs > TTL_MS) {
            entries.remove(key)
            return null
        }
        entry.status
    }

    fun putAll(deckId: String?, results: Map<Pair<String, String>, NaminoriWordStatus>) {
        val now = clock()
        synchronized(lock) {
            results.forEach { (term, status) ->
                entries[CacheKey(deckId, term.first, term.second)] = Entry(status, now)
            }
        }
    }

    fun markExists(deckId: String?, jp: String, kana: String, cardId: String, deckName: String?) {
        val now = clock()
        synchronized(lock) {
            entries[CacheKey(deckId, jp, kana)] = Entry(
                NaminoriWordStatus(card = true, cardId = cardId, deckName = deckName),
                now,
            )
        }
    }

    fun invalidateEntries() {
        synchronized(lock) {
            entries.clear()
            revision++
        }
    }

    fun invalidateAll() {
        synchronized(lock) {
            entries.clear()
            revision++
            tokenInvalid = false
            deckMissing = false
            rateLimitUntilMs = 0L
        }
    }

    fun markTokenInvalid() {
        tokenInvalid = true
    }

    fun clearTokenInvalid() {
        tokenInvalid = false
    }

    fun markDeckMissing() {
        deckMissing = true
    }

    fun clearDeckMissing() {
        deckMissing = false
    }

    fun recordRateLimit(retryAfterSec: Int?) {
        val delaySec = (retryAfterSec ?: DEFAULT_RATE_LIMIT_SEC).coerceIn(MIN_RATE_LIMIT_SEC, MAX_RATE_LIMIT_SEC)
        rateLimitUntilMs = clock() + delaySec * 1_000L
    }

    fun isRateLimited(): Boolean = clock() < rateLimitUntilMs

    internal fun updateIf(expectedGeneration: Long, current: () -> Boolean, update: NaminoriStatusCache.() -> Unit) {
        synchronized(lock) {
            if (revision == expectedGeneration && current()) update()
        }
    }

    companion object {
        const val MAX_ENTRIES = 500
        const val TTL_MS = 5 * 60_000L
        private const val DEFAULT_RATE_LIMIT_SEC = 30
        private const val MIN_RATE_LIMIT_SEC = 5
        private const val MAX_RATE_LIMIT_SEC = 300
    }
}
