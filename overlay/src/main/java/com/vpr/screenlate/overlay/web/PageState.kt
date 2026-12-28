package com.vpr.screenlate.overlay.web

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.displayName
import com.vpr.screenlate.core.common.language.support
import com.vpr.screenlate.core.common.languageName
import com.vpr.screenlate.core.ocr.TextPosition
import com.vpr.screenlate.dictionary.api.model.KanjiResult
import com.vpr.screenlate.dictionary.api.model.LookupResult
import com.vpr.screenlate.overlay.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Colors of the lookup page; e-ink also turns off its animations. */
enum class PageTheme(val css: String) { LIGHT("light"), DARK("dark"), E_INK("eink") }

/**
 * Builds the JSON state that `Popup.render` expects (see the comment at the top of popup.js).
 *
 * The result can be large (Jitendex entries), so it is written in one pass from data classes; call it off the
 * main thread where possible.
 */
object PageState {
    private val json = Json { encodeDefaults = true }

    /**
     * @param matched length of the matched prefix of [text] in code points.
     * @param pending OCR is still refining the text; shows a spinner.
     * @param engine OCR engine label, empty to hide.
     * @param kanji shown instead of [results] and [message]: the first character's kanji entry when no word was found.
     * @param language the language of the lookup, for the labels of [kanji]'s readings.
     */
    fun build(
        context: Context,
        theme: PageTheme,
        text: String,
        matched: Int,
        results: List<LookupResult>,
        message: String?,
        pending: Boolean = false,
        engine: String = "",
        engineKind: String = "",
        hideSource: Boolean = false,
        ocrError: String = "",
        noteWait: Boolean = false,
        kanji: KanjiResult? = null,
        sentence: String = "",
        sentenceEditable: Boolean = false,
        sentenceModified: Boolean = false,
        sentenceRevision: Long = 0L,
        installation: Boolean = false,
        ocrModels: Boolean = false,
        language: Language,
        wordPosition: TextPosition? = null,
        noteSourceId: String? = null,
    ): String = json.encodeToString(
        StateDto(
            theme = theme.css,
            pending = pending,
            noteWait = noteWait,
            engine = engine,
            engineKind = engineKind,
            ocrError = ocrError,
            hideSource = hideSource,
            source = SourceDto(
                text, matched, results.firstOrNull()?.lang ?: kanji?.lang,
                wordPosition?.let { "${it.paragraphIndex}:${it.offset}" },
            ),
            results = results,
            kanji = kanji,
            message = message.takeIf { kanji == null },
            labels = (if (kanji != null) labels(context) + kanjiLabels(context, language) else labels(context)) +
                fallbackLabels(context, results),
            sentence = sentence,
            sentenceEditable = sentenceEditable,
            sentenceModified = sentenceModified,
            sentenceRevision = sentenceRevision,
            noteLanguage = language.code,
            noteSourceId = noteSourceId,
            installation = installation,
            ocrModels = ocrModels,
            compound = compoundLine(context, results),
            rightToLeft = language.support.rightToLeft,
        ),
    )

    /** "Compound: Küchentisch + Lampenschirm" above the entries of a word found only as its parts; empty otherwise. */
    private fun compoundLine(context: Context, results: List<LookupResult>): String {
        val parts = results.firstOrNull()?.compound.orEmpty()
        return if (parts.size < 2) "" else context.getString(R.string.overlay_compound, parts.joinToString(" + "))
    }

    /** Strings of the entries and of the page itself (Copy over a selection), which every view needs. */
    private fun labels(context: Context): Map<String, String> = mapOf(
        "noResults" to context.getString(R.string.overlay_no_results),
        "addNote" to context.getString(R.string.overlay_add_note),
        "addNoteScreenshot" to context.getString(R.string.overlay_add_note_screenshot),
        "addNoteAction" to context.getString(R.string.overlay_add_note_action),
        "updateNoteAction" to context.getString(R.string.overlay_update_note_action),
        "addAsNew" to context.getString(R.string.overlay_add_as_new),
        "attachPicture" to context.getString(R.string.overlay_attach_picture),
        "attachAudio" to context.getString(R.string.overlay_attach_audio),
        "saveAsDefault" to context.getString(R.string.overlay_save_as_default),
        "setUpAttachmentField" to context.getString(R.string.overlay_set_up_anki_field),
        "noteWait" to context.getString(R.string.overlay_note_wait),
        "playAudio" to context.getString(R.string.overlay_play_audio),
        "listen" to context.getString(R.string.audio_editor_listen),
        "copy" to context.getString(R.string.overlay_copy),
        "copyDefinition" to context.getString(R.string.overlay_copy_definition),
        "copySentence" to context.getString(R.string.overlay_copy_sentence),
        "copyTranslation" to context.getString(R.string.overlay_copy_translation),
        "editSentence" to context.getString(R.string.overlay_edit_sentence),
        "editSentenceModified" to context.getString(R.string.overlay_edit_sentence_modified),
        "aiSentenceChanged" to context.getString(R.string.overlay_ai_sentence_changed),
        "openNote" to context.getString(R.string.overlay_open_note),
        "openInAnki" to context.getString(R.string.overlay_open_in_anki),
        "openInOtherDeck" to context.getString(R.string.overlay_open_in_other_deck),
        "addExample" to context.getString(R.string.overlay_add_example),
        "openInNaminori" to context.getString(R.string.overlay_open_in_naminori),
        "openOnNaminoriWeb" to context.getString(R.string.overlay_open_on_naminori_web),
        "enableInNaminori" to context.getString(R.string.overlay_enable_in_naminori),
        "addNoteOtherDeck" to context.getString(R.string.overlay_add_note_other_deck),
        "duplicateChecking" to context.getString(R.string.overlay_duplicate_checking),
        "duplicateCheckFailed" to context.getString(R.string.overlay_duplicate_check_failed),
        "openApp" to context.getString(R.string.overlay_open_app),
        "addAnyway" to context.getString(R.string.overlay_add_anyway),
        "addAnywayWithPicture" to context.getString(R.string.overlay_add_anyway_picture),
        "addAnywayWithAudio" to context.getString(R.string.overlay_add_anyway_audio),
        "addAnywayWithPictureAndAudio" to context.getString(R.string.overlay_add_anyway_picture_audio),
        "addWithPicture" to context.getString(R.string.overlay_add_with_picture),
        "addWithoutPicture" to context.getString(R.string.overlay_add_without_picture),
        "addWithAudio" to context.getString(R.string.overlay_add_with_audio),
        "addWithPictureAndAudio" to context.getString(R.string.overlay_add_with_picture_and_audio),
        "addWithoutAudio" to context.getString(R.string.overlay_add_without_audio),
        "updateNote" to context.getString(R.string.overlay_update_note),
        "updateWithPicture" to context.getString(R.string.overlay_update_picture),
        "updateWithoutPicture" to context.getString(R.string.overlay_update_without_picture),
        "updateWithAudio" to context.getString(R.string.overlay_update_with_audio),
        "updateWithPictureAndAudio" to context.getString(R.string.overlay_update_with_picture_and_audio),
        "audioLoading" to context.getString(R.string.overlay_audio_loading),
        "audioNone" to context.getString(R.string.audio_not_found),
        "close" to context.getString(R.string.overlay_close),
        "pitchDictionaries" to context.getString(R.string.overlay_pitch_dictionaries),
        "transcriptionDictionaries" to context.getString(R.string.overlay_transcription_dictionaries),
        "showAll" to context.getString(R.string.overlay_show_all),
        "ocrError" to context.getString(R.string.overlay_ocr_error_title),
        "translate" to context.getString(R.string.overlay_translate),
        "hideTranslation" to context.getString(R.string.overlay_hide_translation),
        "translating" to context.getString(R.string.overlay_translating),
        "ai" to context.getString(R.string.overlay_ai_button),
        "aiRegenerate" to context.getString(R.string.overlay_ai_regenerate),
        "aiLoading" to context.getString(R.string.overlay_ai_loading),
        "aiCancel" to context.getString(R.string.overlay_ai_cancel),
        "aiCancelNote" to context.getString(R.string.overlay_ai_cancel_note),
        "aiTruncated" to context.getString(R.string.overlay_ai_truncated),
        "aiExpand" to context.getString(R.string.overlay_ai_expand),
        "aiCollapse" to context.getString(R.string.overlay_ai_collapse),
        "installation" to context.getString(R.string.installation_open),
        "ocrModels" to context.getString(R.string.overlay_open_ocr_models),
        "externalGoogleImages" to context.getString(R.string.overlay_external_google_images),
        "externalJpdb" to context.getString(R.string.overlay_external_jpdb),
        "externalNadeshiko" to context.getString(R.string.overlay_external_nadeshiko),
        "externalImmersionKit" to context.getString(R.string.overlay_external_immersion_kit),
        "freqHarmonic" to context.getString(R.string.overlay_freq_harmonic),
        "freqAverage" to context.getString(R.string.overlay_freq_average),
    )

    /** The names of the languages whose dictionaries gave entries of [results] (`LookupResult.fallbackLanguage`). */
    private fun fallbackLabels(context: Context, results: List<LookupResult>): Map<String, String> {
        val locale = context.resources.configuration.locales[0]
        return results.mapNotNullTo(HashSet()) { it.fallbackLanguage }
            .associate { code -> "language_$code" to (Language.of(code)?.displayName(locale) ?: languageName(code, locale)) }
    }

    /** A kanji view; [kanji] without entries shows [message] instead. */
    fun kanji(context: Context, theme: PageTheme, kanji: KanjiResult, message: String?, language: Language): String =
        json.encodeToString(
            StateDto(
                theme = theme.css,
                source = SourceDto(kanji.character, 1, kanji.lang),
                kanji = kanji.takeIf { it.entries.isNotEmpty() },
                message = message.takeIf { kanji.entries.isEmpty() },
                labels = labels(context) + kanjiLabels(context, language),
                rightToLeft = language.support.rightToLeft,
            ),
        )

    private fun kanjiLabels(context: Context, language: Language): Map<String, String> = readingLabels(context, language) + mapOf(
        "stat_strokes" to context.getString(R.string.overlay_kanji_strokes),
        "stat_grade" to context.getString(R.string.overlay_kanji_grade),
        "stat_jlpt" to context.getString(R.string.overlay_kanji_jlpt),
        "stat_freq" to context.getString(R.string.overlay_kanji_frequency),
    )

    /**
     * A character dictionary's two reading fields: on and kun readings of kanji, pinyin of Chinese characters, the
     * Korean reading of Hanja.
     */
    private fun readingLabels(context: Context, language: Language): Map<String, String> = when (language) {
        Language.JAPANESE, Language.ENGLISH, Language.SPANISH, Language.FRENCH, Language.GERMAN, Language.ITALIAN, Language.PORTUGUESE, Language.POLISH, Language.TURKISH, Language.LATVIAN, Language.DUTCH, Language.CZECH, Language.INDONESIAN, Language.MALAY, Language.FILIPINO, Language.VIETNAMESE, Language.RUSSIAN,
        Language.CROATIAN, Language.SERBIAN, Language.UKRAINIAN, Language.BELARUSIAN, Language.GREEK, Language.HINDI, Language.BENGALI, Language.GEORGIAN, Language.ARMENIAN, Language.THAI, Language.KHMER, Language.ARABIC, Language.PERSIAN, Language.HEBREW, Language.KAZAKH, Language.KYRGYZ, Language.SWEDISH, Language.NORWEGIAN, Language.DANISH, Language.ROMANIAN, Language.LATIN, Language.LITHUANIAN, Language.SLOVAK, Language.SLOVENIAN, Language.ESPERANTO, Language.ALBANIAN, Language.SWAHILI, Language.WELSH, Language.IRISH, Language.SCOTTISH_GAELIC, Language.FINNISH, Language.HUNGARIAN, Language.ESTONIAN, Language.AZERBAIJANI, Language.UZBEK, Language.BULGARIAN, Language.MACEDONIAN, Language.MONGOLIAN, Language.MARATHI, Language.TAMIL, Language.TELUGU, Language.KANNADA, Language.TATAR, Language.BASHKIR, Language.ICELANDIC, Language.AFRIKAANS, Language.CATALAN, Language.GALICIAN, Language.URDU, Language.SANSKRIT -> mapOf(
            "onyomi" to context.getString(R.string.overlay_kanji_onyomi),
            "kunyomi" to context.getString(R.string.overlay_kanji_kunyomi),
        )
        Language.CHINESE -> context.getString(R.string.overlay_character_pinyin).let { mapOf("onyomi" to it, "kunyomi" to it) }
        Language.CANTONESE -> context.getString(R.string.overlay_character_jyutping).let { mapOf("onyomi" to it, "kunyomi" to it) }
        Language.KOREAN ->
            context.getString(R.string.overlay_character_korean_reading).let { mapOf("onyomi" to it, "kunyomi" to it) }
    }

    /** Length of the first result's match in code points, for highlighting; one character for a [kanji] entry. */
    fun matchedLength(results: List<LookupResult>, kanji: KanjiResult? = null): Int =
        if (kanji != null) 1 else results.firstOrNull()?.matched?.let { it.codePointCount(0, it.length) } ?: 0

    /**
     * Puts [text] on the clipboard, with [html] for apps that paste formatted text (others take the text); Android
     * shows its own confirmation.
     */
    fun copy(context: Context, text: String, html: String? = null) {
        val label = context.getString(R.string.overlay_copy)
        val clip = if (html.isNullOrEmpty()) ClipData.newPlainText(label, text) else ClipData.newHtmlText(label, text, html)
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    }

    @Serializable
    private data class StateDto(
        val theme: String,
        val installation: Boolean = false,
        /** The message has a button to the language's on-device models. */
        val ocrModels: Boolean = false,
        val pending: Boolean = false,
        /** ➕ is grey and only explains itself until the scan's final text (`noteWaitsForText`). */
        val noteWait: Boolean = false,
        val engine: String = "",
        /** Icon category for the OCR source badge (`lens`, `app_text`, `draft`, `device`, `device_offline`, `device_fallback`). */
        val engineKind: String = "",
        /** Why cloud recognition failed for this scan, shown behind ⚠; empty without a failure. */
        val ocrError: String = "",
        /** The popup starts with the first entry instead of the recognized text (see `Popup` in popup.js). */
        val hideSource: Boolean = false,
        val source: SourceDto,
        val results: List<LookupResult> = emptyList(),
        val kanji: KanjiResult? = null,
        val message: String? = null,
        val labels: Map<String, String> = emptyMap(),
        /** The sentence around the word; a new scan result with the same word and sentence keeps the translation. */
        val sentence: String = "",
        /** Whether tapping `#source` opens the native sentence editor. */
        val sentenceEditable: Boolean = false,
        /** Whether the effective sentence differs from the auto-extracted OCR sentence. */
        val sentenceModified: Boolean = false,
        /** Monotonic revision incremented on committed sentence edits. */
        val sentenceRevision: Long = 0L,
        val noteLanguage: String? = null,
        /** The rendered source identity returned when preparing a note from a screen scan. */
        val noteSourceId: String? = null,
        /** The line above the entries of a compound's parts; empty for a word with its own entry. */
        val compound: String = "",
        /** The language is written right to left: the text, headwords and readings run that way in their places. */
        val rightToLeft: Boolean = false,
    )

    /** @property lang the script of [text] where the language has several, as the results' `lang`. */
    @Serializable
    private data class SourceDto(val text: String, val matched: Int, val lang: String? = null, val position: String? = null)
}
