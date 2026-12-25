package com.vpr.screenlate.core.anki.audio

/**
 * Pure ordering, display-name, and disambiguation rules for offline audio packs and their internal sub-sources.
 */
object OfflineAudioOrdering {
    val DEFAULT_SUB_SOURCES: List<String> = listOf(
        "nhk16",
        "shinmeikai8",
        "forvo",
        "jpod",
        "jpod_alternate",
    )

    private val STRIPPED_EXTENSIONS = listOf(
        ".tar.xz",
        ".tar.gz",
        ".tar.bz2",
        ".tar.zst",
        ".tgz",
        ".txz",
        ".tbz2",
        ".tar",
        ".zip",
        ".sqlite3",
        ".sqlite",
        ".db",
    )

    private val COPY_SUFFIX = Regex("""^(.*?)(\s+\(\d+\))$""")
    private const val MAX_COLLECTION_NAME_LENGTH = 120

    fun defaultSubSourcePriority(source: String): Int =
        DEFAULT_SUB_SOURCES.indexOf(source).takeIf { it >= 0 } ?: DEFAULT_SUB_SOURCES.size

    /** Priority index for [source] using [savedOrder], falling back to [defaultSubSourcePriority] for unseen sources. */
    fun subSourcePriority(source: String, savedOrder: List<String>): Int {
        if (savedOrder.isEmpty()) return defaultSubSourcePriority(source)
        val idx = savedOrder.indexOf(source)
        return if (idx >= 0) idx else savedOrder.size + defaultSubSourcePriority(source)
    }

    /**
     * Orders the distinct non-blank [installedSources] according to [savedOrder], appending any newly installed
     * sub-sources in default priority then lexicographical order.
     */
    fun orderedSubSources(installedSources: Collection<String>, savedOrder: List<String>): List<String> {
        val available = installedSources.asSequence().filter(String::isNotBlank).distinct().toSet()
        if (available.isEmpty()) return emptyList()
        val kept = savedOrder.asSequence().filter { it in available }.distinct().toList()
        val keptSet = kept.toSet()
        val rest = available.filterNot { it in keptSet }
            .sortedWith(compareBy<String>(::defaultSubSourcePriority).thenBy { it })
        return kept + rest
    }

    /** True when the effective order of [installedSources] under [savedOrder] matches the built-in default order. */
    fun isDefaultSubSourceOrder(installedSources: Collection<String>, savedOrder: List<String>): Boolean =
        orderedSubSources(installedSources, savedOrder) == orderedSubSources(installedSources, emptyList())

    /**
     * Moves the item at [index] by [delta] within [orderedSubSources] while keeping any saved entries for
     * temporarily uninstalled sub-sources preserved at the tail.
     */
    fun moveSubSource(
        installedSources: Collection<String>,
        savedOrder: List<String>,
        index: Int,
        delta: Int,
    ): List<String> {
        val ordered = orderedSubSources(installedSources, savedOrder).toMutableList()
        val target = index + delta
        if (index !in ordered.indices || target !in ordered.indices) return savedOrder
        val moved = ordered.removeAt(index)
        ordered.add(target, moved)
        val present = ordered.toSet()
        val inactive = savedOrder.filterNot { it in present }.distinct()
        return ordered + inactive
    }

    /** Human-readable name for an internal SQLite `entries.source` identifier. */
    fun subSourceLabel(source: String): String? = when (source) {
        "nhk16" -> "NHK 2016"
        "shinmeikai8" -> "Shinmeikai 8"
        "forvo" -> "Forvo"
        "jpod" -> "JapanesePod101"
        "jpod_alternate" -> "JapanesePod101 Alt"
        else -> source.takeIf(String::isNotBlank)
    }

    /** Strips archive/database file extensions while keeping disambiguation suffixes such as `" (2)"`. */
    fun cleanCollectionName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return ""
        val suffixMatch = COPY_SUFFIX.matchEntire(trimmed)
        val stem = suffixMatch?.groupValues?.get(1)?.trimEnd() ?: trimmed
        val copySuffix = suffixMatch?.groupValues?.get(2).orEmpty()
        val lower = stem.lowercase()
        val ext = STRIPPED_EXTENSIONS.firstOrNull { lower.endsWith(it) && stem.length > it.length }
        val cleanedStem = if (ext != null) stem.dropLast(ext.length).trimEnd() else stem
        return (cleanedStem.ifEmpty { stem } + copySuffix).trim()
    }

    /**
     * Variant 1 popup subtitle for offline audio clips: shows [defaultLabel] when at most one offline pack is installed
     * for the language, and `"$defaultLabel · <cleanName>"` when 2+ packs exist so clips can be told apart.
     */
    fun offlinePopupSourceLabel(collectionName: String, offlinePackCount: Int, defaultLabel: String): String {
        if (offlinePackCount <= 1) return defaultLabel
        val cleaned = cleanCollectionName(collectionName)
        if (cleaned.isEmpty() || cleaned.equals(defaultLabel, ignoreCase = true)) return defaultLabel
        return "$defaultLabel · $cleaned"
    }

    /** Ensures [baseName] does not collide case-insensitively with [existingNames] by appending `" (2)"`, `" (3)"`, etc. */
    fun disambiguateCollectionName(baseName: String, existingNames: Collection<String>): String {
        val trimmed = baseName.trim().take(MAX_COLLECTION_NAME_LENGTH)
        if (trimmed.isEmpty()) return trimmed
        val taken = existingNames.mapTo(mutableSetOf()) { it.trim().lowercase() }
        if (trimmed.lowercase() !in taken) return trimmed
        var n = 2
        while (true) {
            val suffix = " ($n)"
            val candidate = trimmed.take((MAX_COLLECTION_NAME_LENGTH - suffix.length).coerceAtLeast(1)) + suffix
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }
}
