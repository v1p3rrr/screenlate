package com.vpr.screenlate.settings

import android.content.Context
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.vpr.screenlate.R
import java.text.Normalizer

/**
 * An item in the searchable settings index.
 *
 * @param page The settings page that hosts this setting.
 * @param titleRes The title string resource.
 * @param summaryRes Optional summary/hint string resource.
 * @param sectionRes The section title string resource (e.g. Bubble, Translation).
 * @param iconRes The icon of the section.
 * @param keywords Additional search terms in English.
 */
data class SettingsIndexItem(
    val page: SettingsPage,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int? = null,
    @StringRes val sectionRes: Int,
    @DrawableRes val iconRes: Int,
    val keywords: List<String> = emptyList(),
)

object SettingsIndex {
    val items: List<SettingsIndexItem> = listOf(
        // Bubble
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_visible,
            summaryRes = R.string.bubble_visible_hint,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("floating", "bubble", "tile"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_aim,
            summaryRes = R.string.bubble_aim_hint,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("aim", "finger", "center", "double tap"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_dock_side,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("dock", "edge", "left", "right"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_dock_top_bottom,
            summaryRes = R.string.bubble_dock_top_bottom_hint,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("top", "bottom", "gestures"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_highlight,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("highlight", "word"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_haptics,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("vibration", "haptic"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_color_title,
            summaryRes = R.string.bubble_color_use_app_hint,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("color", "accent", "theme"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BUBBLE,
            titleRes = R.string.bubble_hidden_apps,
            summaryRes = R.string.bubble_hidden_apps_hint,
            sectionRes = R.string.bubble_title,
            iconRes = R.drawable.ic_touch_app,
            keywords = listOf("hidden", "apps", "blacklist"),
        ),

        // Recognition
        SettingsIndexItem(
            page = SettingsPage.RECOGNITION,
            titleRes = R.string.bubble_ocr_engines,
            summaryRes = R.string.bubble_ocr_engines_info,
            sectionRes = R.string.recognition_title,
            iconRes = R.drawable.ic_document_scanner,
            keywords = listOf("lens", "ml kit", "ocr", "engines", "cloud"),
        ),
        SettingsIndexItem(
            page = SettingsPage.RECOGNITION,
            titleRes = R.string.bubble_small_text,
            summaryRes = R.string.bubble_small_text_hint,
            sectionRes = R.string.recognition_title,
            iconRes = R.drawable.ic_document_scanner,
            keywords = listOf("boost", "small text", "crops"),
        ),
        SettingsIndexItem(
            page = SettingsPage.RECOGNITION,
            titleRes = R.string.bubble_ocr_saving,
            summaryRes = R.string.bubble_ocr_saving_hint,
            sectionRes = R.string.recognition_title,
            iconRes = R.drawable.ic_document_scanner,
            keywords = listOf("saving", "cpu", "delay"),
        ),
        SettingsIndexItem(
            page = SettingsPage.RECOGNITION,
            titleRes = R.string.bubble_read_app_text,
            summaryRes = R.string.bubble_read_app_text_hint,
            sectionRes = R.string.recognition_title,
            iconRes = R.drawable.ic_document_scanner,
            keywords = listOf("accessibility", "app text"),
        ),
        SettingsIndexItem(
            page = SettingsPage.RECOGNITION,
            titleRes = R.string.bubble_app_text_only,
            summaryRes = R.string.bubble_app_text_only_hint,
            sectionRes = R.string.recognition_title,
            iconRes = R.drawable.ic_document_scanner,
            keywords = listOf("app text only", "e-ink"),
        ),

        // Lookup
        SettingsIndexItem(
            page = SettingsPage.LOOKUP,
            titleRes = R.string.lookup_scanning,
            sectionRes = R.string.lookup_title,
            iconRes = R.drawable.ic_manage_search,
            keywords = listOf("max results"),
        ),
        SettingsIndexItem(
            page = SettingsPage.LOOKUP,
            titleRes = R.string.lookup_merge_variants,
            summaryRes = R.string.lookup_merge_variants_hint,
            sectionRes = R.string.lookup_title,
            iconRes = R.drawable.ic_manage_search,
            keywords = listOf("merge", "variants"),
        ),
        SettingsIndexItem(
            page = SettingsPage.LOOKUP,
            titleRes = R.string.lookup_romaji,
            summaryRes = R.string.lookup_romaji_hint,
            sectionRes = R.string.lookup_title,
            iconRes = R.drawable.ic_manage_search,
            keywords = listOf("romaji"),
        ),
        SettingsIndexItem(
            page = SettingsPage.LOOKUP,
            titleRes = R.string.lookup_text_replacements,
            summaryRes = R.string.lookup_text_replacements_hint,
            sectionRes = R.string.lookup_title,
            iconRes = R.drawable.ic_manage_search,
            keywords = listOf("replacements"),
        ),

        // Dictionaries
        SettingsIndexItem(
            page = SettingsPage.DICTIONARIES,
            titleRes = R.string.dictionaries_title,
            summaryRes = R.string.dictionaries_order_hint,
            sectionRes = R.string.home_dictionaries_title,
            iconRes = R.drawable.ic_library_books,
            keywords = listOf("yomitan", "import"),
        ),
        SettingsIndexItem(
            page = SettingsPage.DICTIONARIES,
            titleRes = R.string.dictionaries_import_file,
            sectionRes = R.string.home_dictionaries_title,
            iconRes = R.drawable.ic_library_books,
            keywords = listOf("zip", "import"),
        ),
        SettingsIndexItem(
            page = SettingsPage.DICTIONARIES,
            titleRes = R.string.dictionaries_catalog,
            sectionRes = R.string.home_dictionaries_title,
            iconRes = R.drawable.ic_library_books,
            keywords = listOf("jmdict", "wiktionary"),
        ),
        SettingsIndexItem(
            page = SettingsPage.DICTIONARIES,
            titleRes = R.string.dictionaries_download_source_label,
            summaryRes = R.string.dictionaries_download_source_hint_original,
            sectionRes = R.string.home_dictionaries_title,
            iconRes = R.drawable.ic_library_books,
            keywords = listOf("download source", "mirror", "screenlate", "original"),
        ),
        SettingsIndexItem(
            page = SettingsPage.DICTIONARIES,
            titleRes = R.string.dictionaries_sort_harmonic,
            summaryRes = R.string.dictionaries_sort_aggregate_hint,
            sectionRes = R.string.home_dictionaries_title,
            iconRes = R.drawable.ic_library_books,
            keywords = listOf("harmonic", "frequency"),
        ),

        // Flashcards (Anki & Naminori)
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.flashcards_profiles_title,
            summaryRes = R.string.flashcards_profiles_hint,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("flashcards", "profiles", "anki", "ankidroid", "naminori"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.naminori_name,
            summaryRes = R.string.naminori_overview_short,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("naminori", "flashcards", "japanese", "token", "srs"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_deck,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("deck", "anki", "ankidroid", "flashcards", "naminori"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_model,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("note type", "model"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_fields,
            summaryRes = R.string.anki_fields_hint,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("fields", "expression", "reading", "glossary"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_tags,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("tags"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_screenshot_by_default,
            summaryRes = R.string.anki_screenshot_by_default_hint,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("screenshot"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_remember_crop_area,
            summaryRes = R.string.anki_remember_crop_area_hint,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("crop", "area"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ANKI,
            titleRes = R.string.anki_duplicate_check,
            sectionRes = R.string.anki_title,
            iconRes = R.drawable.ic_style,
            keywords = listOf("duplicates", "overlap"),
        ),

        // Audio
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_playback,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("playback", "audio"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_auto_play,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("autoplay"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_volume,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("volume", "sound"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_sources,
            summaryRes = R.string.audio_sources_hint,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("jpod", "forvo", "server", "tts"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_pack_title,
            summaryRes = R.string.audio_pack_formats,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("offline", "audio", "pack", "forvo", "shtooka", "local"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_pack_only,
            summaryRes = R.string.audio_pack_only_hint,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("offline", "only", "local", "collections"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.audio_regions,
            summaryRes = R.string.audio_regions_hint,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("regions", "accents"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AUDIO,
            titleRes = R.string.video_auto_pause_card_title,
            summaryRes = R.string.video_auto_pause_toggle_hint,
            sectionRes = R.string.audio_title,
            iconRes = R.drawable.ic_volume_up,
            keywords = listOf("video", "pause", "resume", "media session"),
        ),

        // Popup
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.video_auto_pause_card_title,
            summaryRes = R.string.video_auto_pause_toggle_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("video", "pause", "resume", "media session"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_tap_lookup,
            summaryRes = R.string.popup_tap_lookup_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("tap lookup", "definitions"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_hide_outside_tap,
            summaryRes = R.string.popup_hide_outside_tap_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("outside tap", "dismiss"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_hide_after_add,
            summaryRes = R.string.popup_hide_after_add_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("anki add", "hide after add"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_hide_off_word,
            summaryRes = R.string.popup_hide_off_word_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("off word"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_show_source,
            summaryRes = R.string.popup_show_source_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("source text"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_copy_switch,
            summaryRes = R.string.popup_copy_switch_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("copy", "html"),
        ),
        SettingsIndexItem(
            page = SettingsPage.POPUP,
            titleRes = R.string.popup_font_title,
            summaryRes = R.string.popup_font_hint,
            sectionRes = R.string.popup_settings_title,
            iconRes = R.drawable.ic_web_asset,
            keywords = listOf("font", "scale", "css"),
        ),

        // Translation
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_button,
            summaryRes = R.string.translation_button_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("translate button"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_anki,
            summaryRes = R.string.translation_anki_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("sentence translation"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_services_title,
            summaryRes = R.string.translation_services_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("bing", "google", "edge"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_external_app_title,
            summaryRes = R.string.translation_external_app_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("deepl", "papago", "yandex", "external", "app"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_language_title,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("target language"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_test_title,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_ai_default,
            summaryRes = R.string.translation_ai_default_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("ai", "translation", "default"),
        ),
        SettingsIndexItem(
            page = SettingsPage.TRANSLATION,
            titleRes = R.string.translation_ai_anki,
            summaryRes = R.string.translation_ai_anki_hint,
            sectionRes = R.string.translation_title,
            iconRes = R.drawable.ic_translate,
            keywords = listOf("ai", "anki", "timeout", "translation"),
        ),

        // AI
        SettingsIndexItem(
            page = SettingsPage.AI,
            titleRes = R.string.ai_connection_title,
            summaryRes = R.string.ai_connection_hint,
            sectionRes = R.string.ai_title,
            iconRes = R.drawable.ic_ai,
            keywords = listOf("ai", "llm", "openai", "claude", "anthropic", "gemini", "deepseek", "ollama", "api key", "model", "endpoint"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AI,
            titleRes = R.string.ai_external_apps_title,
            summaryRes = R.string.ai_external_apps_hint,
            sectionRes = R.string.ai_title,
            iconRes = R.drawable.ic_ai,
            keywords = listOf("ai", "external", "app", "share", "copy", "prompt", "intent"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AI,
            titleRes = R.string.ai_answer_language_title,
            summaryRes = R.string.ai_answer_language_hint,
            sectionRes = R.string.ai_title,
            iconRes = R.drawable.ic_ai,
            keywords = listOf("ai", "answer language", "explanation"),
        ),
        SettingsIndexItem(
            page = SettingsPage.AI,
            titleRes = R.string.ai_scenarios_title,
            summaryRes = R.string.ai_scenarios_hint,
            sectionRes = R.string.ai_title,
            iconRes = R.drawable.ic_ai,
            keywords = listOf("ai", "prompts", "scenarios", "explain", "breakdown"),
        ),

        // Camera
        SettingsIndexItem(
            page = SettingsPage.CAMERA,
            titleRes = R.string.camera_title,
            summaryRes = R.string.settings_camera_summary,
            sectionRes = R.string.camera_title,
            iconRes = R.drawable.ic_photo_camera,
            keywords = listOf("photo", "camera"),
        ),

        // Appearance
        SettingsIndexItem(
            page = SettingsPage.APPEARANCE,
            titleRes = R.string.settings_theme_title,
            sectionRes = R.string.appearance_title,
            iconRes = R.drawable.ic_palette,
            keywords = listOf("theme", "dark", "light"),
        ),
        SettingsIndexItem(
            page = SettingsPage.APPEARANCE,
            titleRes = R.string.settings_colors_title,
            summaryRes = R.string.settings_colors_hint,
            sectionRes = R.string.appearance_title,
            iconRes = R.drawable.ic_palette,
            keywords = listOf("palette", "custom color"),
        ),
        SettingsIndexItem(
            page = SettingsPage.APPEARANCE,
            titleRes = R.string.eink_title,
            summaryRes = R.string.eink_hint,
            sectionRes = R.string.appearance_title,
            iconRes = R.drawable.ic_palette,
            keywords = listOf("e-ink"),
        ),
        SettingsIndexItem(
            page = SettingsPage.APPEARANCE,
            titleRes = R.string.settings_language,
            sectionRes = R.string.appearance_title,
            iconRes = R.drawable.ic_palette,
            keywords = listOf("app language", "english"),
        ),

        // Background
        SettingsIndexItem(
            page = SettingsPage.BACKGROUND,
            titleRes = R.string.background_battery_title,
            sectionRes = R.string.background_title,
            iconRes = R.drawable.ic_battery,
            keywords = listOf("battery", "dontkillmyapp"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BACKGROUND,
            titleRes = R.string.background_launch_title,
            summaryRes = R.string.background_launch_text,
            sectionRes = R.string.background_title,
            iconRes = R.drawable.ic_battery,
            keywords = listOf("auto-launch", "background"),
        ),
        SettingsIndexItem(
            page = SettingsPage.BACKGROUND,
            titleRes = R.string.background_allowlist_title,
            summaryRes = R.string.background_allowlist_text,
            sectionRes = R.string.background_title,
            iconRes = R.drawable.ic_battery,
            keywords = listOf("recents", "lock", "force-stop"),
        ),

        // Backup
        SettingsIndexItem(
            page = SettingsPage.BACKUP,
            titleRes = R.string.backup_title,
            summaryRes = R.string.backup_create_hint,
            sectionRes = R.string.backup_title,
            iconRes = R.drawable.ic_backup,
            keywords = listOf("backup", "export", "restore"),
        ),

        // About
        SettingsIndexItem(
            page = SettingsPage.ABOUT,
            titleRes = R.string.about_title,
            sectionRes = R.string.about_title,
            iconRes = R.drawable.ic_info,
            keywords = listOf("about", "version"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ABOUT,
            titleRes = R.string.about_logs,
            summaryRes = R.string.about_logs_hint,
            sectionRes = R.string.about_title,
            iconRes = R.drawable.ic_info,
            keywords = listOf("logs"),
        ),
        SettingsIndexItem(
            page = SettingsPage.ABOUT,
            titleRes = R.string.about_libraries,
            sectionRes = R.string.about_title,
            iconRes = R.drawable.ic_info,
            keywords = listOf("libraries", "notices", "licenses"),
        ),
    ).let { list ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            list + SettingsIndexItem(
                page = SettingsPage.RECOGNITION,
                titleRes = R.string.recognition_multi_window_capture,
                summaryRes = R.string.recognition_multi_window_capture_hint,
                sectionRes = R.string.recognition_title,
                iconRes = R.drawable.ic_document_scanner,
                keywords = listOf("pip", "mini window", "split screen", "floating"),
            )
        } else {
            list
        }
    }.let { list ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            list + SettingsIndexItem(
                page = SettingsPage.AUDIO,
                titleRes = R.string.sentence_audio_normalize,
                summaryRes = R.string.sentence_audio_normalize_hint,
                sectionRes = R.string.audio_title,
                iconRes = R.drawable.ic_volume_up,
                keywords = listOf("normalize", "volume", "loudness", "gain", "sentence"),
            )
        } else {
            list
        }
    }.let { list -> list + AboutDiagnosticsSupport.searchIndexItems() }

    private val DIACRITICS = "\\p{M}+".toRegex()
    private val WHITESPACE = "\\s+".toRegex()

    private fun String.normalizeForSearch(): String =
        Normalizer.normalize(this, Normalizer.Form.NFD).replace(DIACRITICS, "").lowercase()

    /**
     * Filters indexed items against [query].
     * Query is split into tokens; an item matches if every query token appears in its title, summary,
     * section title, or extra keywords (case-insensitive, diacritic-insensitive).
     */
    fun search(query: String, resolveString: (Int) -> String): List<SettingsIndexItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = trimmed.normalizeForSearch().split(WHITESPACE).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        return items.filter { item ->
            val title = resolveString(item.titleRes).normalizeForSearch()
            val summary = item.summaryRes?.let { resolveString(it).normalizeForSearch() } ?: ""
            val section = resolveString(item.sectionRes).normalizeForSearch()
            val keywords = item.keywords.map { it.normalizeForSearch() }

            tokens.all { token ->
                title.contains(token) ||
                    summary.contains(token) ||
                    section.contains(token) ||
                    keywords.any { it.contains(token) }
            }
        }
    }

    fun search(query: String, context: Context): List<SettingsIndexItem> =
        search(query) { context.getString(it) }
}
