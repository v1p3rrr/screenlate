package com.vpr.screenlate.dictionary.engine.hoshidicts

/**
 * JNI surface of `libscreenlate_hoshidicts.so` (see `src/main/cpp/jni_bridge.cpp`).
 *
 * Strings are passed as UTF-8 byte arrays and structured results come back as UTF-8 JSON. Calls that take a
 * session handle must not run concurrently with each other.
 */
internal object HoshidictsNative {
    init {
        System.loadLibrary("screenlate_hoshidicts")
    }

    external fun create(): Long

    external fun destroy(handle: Long)

    /**
     * [headwordMarks]: JSON of `{code: {marks, bases, every_headword, replacements, further_replacements,
     * lemmas_as_written, forms_in_script, mark_bases, letter_marks, letter_bases, comparative_prefixes, dropped_forms,
     * ending_replacements, fold_marks}}`, the languages' `LanguageSupport.headwordMarks`.
     */
    external fun importDictionary(
        zipPath: ByteArray,
        outputDir: ByteArray,
        lowRam: Boolean,
        headwordMarks: ByteArray,
        formsOnly: Boolean,
    ): ByteArray

    external fun load(
        handle: Long,
        terms: Array<ByteArray>,
        frequencies: Array<ByteArray>,
        pitches: Array<ByteArray>,
        kanji: Array<ByteArray>,
    )

    external fun lookup(
        handle: Long,
        text: ByteArray,
        maxResults: Int,
        scanLength: Int,
        frequencyDictionary: ByteArray?,
        frequencyOrder: Int,
        primaryReading: ByteArray?,
    ): ByteArray

    /** Whether Yomitan's language code for [language] (ISO 639-1) is loaded into the session. */
    external fun hasLanguage(handle: Long, language: ByteArray): Boolean

    /** Loads [script], the language's bundle (`assets/yomitan-language`), into the session. */
    external fun loadLanguage(handle: Long, language: ByteArray, script: ByteArray)

    /**
     * Lookup through the language's bundle: its deinflection candidates, exact queries, form-of entries followed.
     * Returns JSON of `{results, headwords}`: the results, and the scanned texts that are headwords of a dictionary
     * loaded for its forms only (`listed_headword_texts`).
     *
     * @param resolution `word` or `letter` (Yomitan's search resolution).
     * @param fromOcr the text was recognized in a screenshot: the bundle adds its processors for misread letters.
     */
    external fun lookupLanguage(
        handle: Long,
        language: ByteArray,
        text: ByteArray,
        resolution: ByteArray,
        maxResults: Int,
        scanLength: Int,
        frequencyDictionary: ByteArray?,
        frequencyDescending: Boolean,
        primaryReading: ByteArray?,
        fromOcr: Boolean,
        preferDictionaryForms: Boolean,
    ): ByteArray

    external fun styles(handle: Long): ByteArray

    external fun media(handle: Long, dictionary: ByteArray, path: ByteArray): ByteArray?

    external fun kanji(handle: Long, character: ByteArray): ByteArray

    /** Verifies a dictionary directory structurally on disk without mutating a session. */
    external fun verify(directory: ByteArray): Boolean
}
