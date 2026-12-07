package com.vpr.screenlate.dictionary.api

import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.language.SearchResolution
import com.vpr.screenlate.dictionary.api.model.DictionaryStyle
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import java.io.File

/**
 * Storage and lookup backend for Yomitan dictionaries. Implementations live in `dictionary:engine-*` modules and
 * are bound with Hilt; the rest of the app only sees this interface.
 *
 * Implementations are safe to call from any thread and serialize access to their native state internally.
 */
interface DictionaryEngine {
    /**
     * Converts a Yomitan archive into the engine's format inside a new subdirectory of [outputDir]. With [formsOnly],
     * only the inflected forms the archive lists are kept, for lookups in the other dictionaries of its language, and a
     * list of its headwords without their definitions; the title gets
     * [com.vpr.screenlate.dictionary.api.registry.FORMS_ONLY_TITLE_SUFFIX].
     *
     * @throws DictionaryImportException if the archive is not a valid dictionary, or with [formsOnly] lists no forms.
     */
    suspend fun import(archive: File, outputDir: File, formsOnly: Boolean = false): ImportedDictionary

    /** Replaces the set of dictionaries used by [lookup]; lists are in priority order. */
    suspend fun load(dictionaries: DictionarySet)

    suspend fun lookup(text: String, options: LookupOptions = LookupOptions()): List<LookupResult>

    /** `styles.css` of the loaded term dictionaries that have one. */
    suspend fun styles(): List<DictionaryStyle>

    /** A media file (image) referenced by a glossary, or null if the dictionary has no such file. */
    suspend fun media(dictionary: String, path: String): ByteArray?

    suspend fun kanji(character: String): KanjiResult

    /**
     * Whether the engine's files in [directory] (one dictionary, see [import]) are whole; a file cut short by a data
     * transfer makes the dictionary count as broken, as missing files do.
     */
    fun isComplete(directory: File): Boolean = true

    /**
     * Deep structural check of [directory], used after import and when manually scanning pre-existing installations
     * that have no recorded file hashes yet.
     */
    fun verifyStructure(directory: File): Boolean = isComplete(directory)
}

/** Engine directories to load, each list in priority order. A directory may appear in several lists. */
data class DictionarySet(
    val terms: List<File> = emptyList(),
    val frequencies: List<File> = emptyList(),
    val pitches: List<File> = emptyList(),
    val kanji: List<File> = emptyList(),
)

/**
 * @property scanLength maximum number of characters of the lookup string to consider.
 * @property frequencyDictionary title of the frequency dictionary used for sorting; null disables it.
 * @property primaryReading terms with this reading are sorted first.
 * @property language language of the text; decides its text processing and deinflection.
 * @property searchResolution how the text is shortened when a longer match fails; the language's own when null.
 * @property fromOcr the text was recognized in a screenshot (on the device or in the cloud), not read from an app or
 * typed: the lookup also tries the letters recognition misreads (Welsh tý as tŷ).
 */
data class LookupOptions(
    val maxResults: Int = 16,
    val scanLength: Int = 16,
    val frequencyDictionary: String? = null,
    val frequencyOrder: FrequencyOrder = FrequencyOrder.ASCENDING,
    val primaryReading: String? = null,
    val language: Language = Language.JAPANESE,
    val searchResolution: SearchResolution? = null,
    val fromOcr: Boolean = false,
)

enum class FrequencyOrder {
    /** Lower values are more frequent (rank-based dictionaries). */
    ASCENDING,

    /** Higher values are more frequent (occurrence-based dictionaries). */
    DESCENDING,

    DISABLED,
}

/**
 * Sentinel IDs and titles for aggregate frequency sorting (harmonic mean or arithmetic average across all enabled
 * rank-based frequency dictionaries). Stored in the same `sort_dictionary_id` preference as real dictionary IDs
 * (which are positive Room row IDs).
 */
object FrequencySort {
    const val HARMONIC_ID = -1L
    const val AVERAGE_ID = -2L
    const val HARMONIC_TITLE = "__harmonic__"
    const val AVERAGE_TITLE = "__average__"
    const val HARMONIC_MODE = "harmonic"
    const val AVERAGE_MODE = "average"

    fun isAggregateId(id: Long?): Boolean = id == HARMONIC_ID || id == AVERAGE_ID

    fun isAggregateTitle(title: String?): Boolean = title == HARMONIC_TITLE || title == AVERAGE_TITLE

    fun titleForId(id: Long?): String? = when (id) {
        HARMONIC_ID -> HARMONIC_TITLE
        AVERAGE_ID -> AVERAGE_TITLE
        else -> null
    }

    fun idForTitle(title: String?): Long? = when (title) {
        HARMONIC_TITLE -> HARMONIC_ID
        AVERAGE_TITLE -> AVERAGE_ID
        else -> null
    }

    fun modeForId(id: Long?): String? = when (id) {
        HARMONIC_ID -> HARMONIC_MODE
        AVERAGE_ID -> AVERAGE_MODE
        else -> null
    }

    /** Whether a frequency dictionary with [frequencyMode] uses rank-based values eligible for aggregate sorting. */
    fun isRankBased(frequencyMode: String?): Boolean = frequencyMode != "occurrence-based"
}

/** Result of a successful import. [directory] is where the engine placed the converted dictionary. */
data class ImportedDictionary(
    val directory: File,
    val metadata: DictionaryMetadata,
)

/** Fields of a Yomitan `index.json` plus entry counts. */
data class DictionaryMetadata(
    val title: String,
    val revision: String,
    val sourceLanguage: String? = null,
    val targetLanguage: String? = null,
    val frequencyMode: String? = null,
    val isUpdatable: Boolean = false,
    val indexUrl: String? = null,
    val downloadUrl: String? = null,
    val author: String? = null,
    val url: String? = null,
    val description: String? = null,
    val attribution: String? = null,
    val termCount: Long = 0,
    val frequencyCount: Long = 0,
    val pitchCount: Long = 0,
    val kanjiCount: Long = 0,
    val mediaCount: Long = 0,
)

class DictionaryImportException(message: String, cause: Throwable? = null) : Exception(message, cause)
