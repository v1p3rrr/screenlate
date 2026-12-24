package com.vpr.screenlate.dictionary.api

import com.vpr.screenlate.core.common.language.LanguageSupport
import com.vpr.screenlate.core.common.language.MappedText
import com.vpr.screenlate.dictionary.api.settings.LookupSettings
import com.vpr.screenlate.dictionary.api.settings.TextReplacement
import java.util.concurrent.Callable
import java.util.Collections
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock

/** Applies user-defined [TextReplacement] rules safely with regex validation, step-limit, timeout, circuit-breaker and expansion guards. */
object TextReplacements {
    private data class RuleKey(val pattern: String, val ignoreCase: Boolean)
    private val compiled = object : LinkedHashMap<TextReplacement, Regex?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextReplacement, Regex?>): Boolean =
            size > MAX_COMPILED_RULES
    }

    private val regexExecutor = ThreadPoolExecutor(
        0,
        MAX_REGEX_THREADS,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
    ) { runnable ->
        Thread(runnable, "screenlate-regex").apply { isDaemon = true }
    }

    private val regexPermits = Semaphore(MAX_REGEX_THREADS)
    private val quarantined = Collections.synchronizedSet(mutableSetOf<RuleKey>())
    private val ruleLocks = Array(MAX_REGEX_THREADS) { ReentrantLock() }

    /** Applies enabled [rules] in order to [text], returning the transformed string (or [text] if unchanged). */
    fun apply(text: String, rules: List<TextReplacement>): String =
        applyMapped(MappedText.identity(text), rules)?.text ?: text

    /**
     * Applies enabled [rules] in order to [input], preserving source-index mapping. Invalid regexes, bad replacement
     * group references, ReDoS backtracking (bounded by input length, [MAX_REGEX_STEPS] on JVM, [REGEX_TIMEOUT_MS] wall
     * time, and session quarantine on first timeout) and runaway expansions are safely skipped.
     */
    fun applyMapped(input: MappedText, rules: List<TextReplacement>): MappedText? {
        val active = rules.filter { it.enabled && it.pattern.isNotEmpty() }
        if (active.isEmpty()) return null
        val maxLength = maxOf(input.text.length * MAX_EXPANSION_FACTOR, MIN_EXPANSION_LIMIT)
        var current = input
        for (rule in active) {
            if (rule.regex && current.text.length > MAX_REGEX_INPUT_CHARS) continue
            val next = if (rule.regex) {
                replaceWithTimeout(current, rule)
            } else {
                val regex = compile(rule) ?: continue
                runCatching { current.replace(regex, rule.replacement.replace("$", "$$")) }.getOrNull()
            } ?: continue
            if (next.text.length <= maxLength) current = next
        }
        return current.takeIf { it.text != input.text }
    }

    private fun replaceWithTimeout(current: MappedText, rule: TextReplacement): MappedText? {
        val key = RuleKey(rule.pattern, rule.ignoreCase)
        if (key in quarantined) return null
        // Concurrent lookups must not submit several copies of a rule before its first timeout.
        val lock = ruleLocks[Math.floorMod(key.hashCode(), ruleLocks.size)]
        try {
            if (!lock.tryLock(REGEX_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
            try {
                if (key in quarantined || !regexPermits.tryAcquire(REGEX_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null
                val task = object : FutureTask<MappedText?>(Callable {
                    compile(rule)?.let { current.replace(it, rule.replacement, MAX_REGEX_STEPS) }
                }) {
                    override fun run() {
                        try {
                            super.run()
                        } finally {
                            // Future.cancel may return while Android's native matcher is still running.
                            regexPermits.release()
                        }
                    }
                }
                try {
                    regexExecutor.execute(task)
                } catch (_: RejectedExecutionException) {
                    regexPermits.release()
                    return null
                }
                return try {
                    task.get(REGEX_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    quarantine(key)
                    task.cancel(true)
                    null
                } catch (e: ExecutionException) {
                    if (e.cause is MappedText.RegexStepLimitException) quarantine(key)
                    null
                } catch (e: InterruptedException) {
                    task.cancel(true)
                    throw e
                }
            } finally {
                lock.unlock()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }
    }

    private fun quarantine(key: RuleKey) = synchronized(quarantined) {
        if (quarantined.size < MAX_QUARANTINED_RULES) quarantined.add(key)
        Unit
    }

    internal fun isQuarantined(rule: TextReplacement): Boolean =
        rule.regex && RuleKey(rule.pattern, rule.ignoreCase) in quarantined

    internal fun clearQuarantine() {
        quarantined.clear()
    }

    private fun compile(rule: TextReplacement): Regex? {
        val key = rule.copy(replacement = "")
        synchronized(compiled) {
            if (compiled.containsKey(key)) return compiled[key]
        }
        val regex = runCatching {
            val pattern = if (rule.regex) rule.pattern else Regex.escape(rule.pattern)
            val options = if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            Regex(pattern, options)
        }.getOrNull()
        synchronized(compiled) { compiled[key] = regex }
        return regex
    }

    private const val MAX_EXPANSION_FACTOR = 4
    private const val MIN_EXPANSION_LIMIT = 512
    internal const val MAX_REGEX_INPUT_CHARS = 256
    private const val MAX_REGEX_STEPS = 50_000
    private const val REGEX_TIMEOUT_MS = 50L
    private const val MAX_REGEX_THREADS = 4
    private const val MAX_QUARANTINED_RULES = 256
    private const val MAX_COMPILED_RULES = 128
}

/**
 * The texts a lookup searches: the original, the result of user-defined text replacements, the language's spelling
 * variants, the text in the chosen script when every word is shown in it, and their romaji conversions.
 */
internal object LookupVariants {
    fun of(text: String, settings: LookupSettings, support: LanguageSupport): List<MappedText> {
        val original = MappedText.identity(text)
        return of(original, TextReplacements.applyMapped(original, settings.textReplacements), settings, support)
    }

    fun of(original: MappedText, replaced: MappedText?, settings: LookupSettings, support: LanguageSupport): List<MappedText> {
        val roots = listOfNotNull(original, replaced?.takeIf { it.text != original.text && it.text.isNotEmpty() })
        val script = settings.script?.takeIf { settings.fixedScript }
        val base = roots.flatMap { root ->
            listOf(root) + support.spellingVariants(root) + script?.let { support.inScript(root, it) }.orEmpty()
        }
        val all = if (settings.romaji) base.flatMap { listOfNotNull(it, support.fromLatin(it)) } else base
        return all.distinctBy { it.text }
    }
}
