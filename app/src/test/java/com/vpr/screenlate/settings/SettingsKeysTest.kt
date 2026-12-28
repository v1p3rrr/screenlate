package com.vpr.screenlate.settings

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.backup.BackupPreferences
import com.vpr.screenlate.backup.BackupSection
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.overlay.settings.OverlaySettingsRepository
import org.junit.Test

class SettingsKeysTest {

    private val sections = mapOf(
        SettingsSection.BUBBLE to listOf(
            "overlay_bubble_visible", "overlay_dock_side", "overlay_dock_y", "overlay_aim_mode", "overlay_aim_cycle", "overlay_highlight_word",
            "overlay_haptics", "overlay_hidden_packages", "overlay_bubble_size_dp", "overlay_dock_top_bottom",
            "e_ink_bubble_before", "e_ink_bubble_after", "overlay_bubble_use_app_color", "overlay_bubble_custom_color",
        ),
        SettingsSection.RECOGNITION to listOf(
            "overlay_text_source", "overlay_small_text", "overlay_ocr_engines", "overlay_ocr_saving",
            "overlay_multi_window_capture", "ocr_model", "ocr_model_en",
        ),
        SettingsSection.BACKGROUND to listOf("overlay_keep_alive"),
        SettingsSection.LOOKUP to listOf(
            "lookup_scan_length", "lookup_max_results", "lookup_romaji", "lookup_single_kanji",
            "lookup_merge_variants", "lookup_text_replacements",
            "lookup_scan_length_en", "lookup_single_kanji_en", "lookup_merge_variants_en", "lookup_text_replacements_en",
        ),
        SettingsSection.ANKI to listOf(
            "anki_settings", "anki_settings_en", "anki_remember_crop_area", "anki_crop_portrait", "anki_crop_landscape",
            "flashcard_last_saved_note", "anki_last_added_note",
        ),
        SettingsSection.AUDIO to listOf(
            "audio_settings", "audio_sources_chosen", "audio_settings_en",
            "sentence_recording_enabled", "sentence_audio_default_editor", "sentence_audio_normalize",
            "sentence_audio_history_millis", "sentence_audio_waiting_millis", "sentence_audio_editor_millis",
            "sentence_audio_min_silence_millis", "sentence_audio_silence_margin_millis",
            "sentence_audio_fine_controls_open", "sentence_audio_nudge_step_millis",
        ),
        SettingsSection.POPUP to listOf(
            "popup_font", "popup_font_all_text", "popup_font_size", "popup_text_weight", "popup_letter_thickness",
            "popup_custom_css", "popup_copy_definitions", "popup_copy_mode", "overlay_show_source_text", "e_ink_font_before",
            "e_ink_font_after", "popup_hide_after_add", "popup_hide_off_word", "popup_hide_outside_tap", "popup_font_en", "popup_font_all_text_en",
            "popup_custom_css_en", "popup_pronunciation_colors", "popup_pronunciation_colors_en",
            "popup_external_google_images", "popup_external_jpdb", "popup_external_nadeshiko", "popup_external_immersion_kit",
            "popup_collapsed_dictionaries", "popup_video_auto_pause", "popup_video_auto_resume",
            OverlaySettingsRepository.VIDEO_AUTO_RESUME_TOUCHED_KEY,
        ),
        SettingsSection.TRANSLATION to listOf(
            "translation_button", "translation_anki", "translation_services", "translation_language",
            "translation_favorites", "translation_external_app",
        ),
        SettingsSection.AI to listOf(
            "ai_profiles", "ai_active_profile", "ai_external_apps", "ai_default_target",
            "ai_answer_language", "ai_scenarios",
            "ai_translation_default", "ai_anki_auto_translate", "ai_anki_timeout_sec",
        ),
        SettingsSection.APPEARANCE to listOf(
            "theme_mode", "theme_colors", "theme_color_mode", "theme_color_preset", "theme_color_custom", "e_ink",
        ),
    )
    private val globalOnly = listOf(
        "update_announce", "update_announced_tag", "e_ink_hint_seen", "background_tip_seen", "onboarding_sentence_audio_seen", "notification_permission_asked",
        "accessibility_agreed", "download_source", "language_script_zh", "language_fixed_script_zh", "backup_sections_off", "backup_fonts_on",
        "backup_fonts_flipped", "backup_dictionaries_on", "backup_dictionaries_flipped", "backup_languages_on",
        "backup_languages_flipped",
    )
    /** Turned-on languages: kept like the dictionaries they need. */
    private val languages = listOf("languages_turned_on", "language_active", "languages_starred", "language_flags")
    private val kept = languages + listOf(
        "sort_dictionary_id", "sort_dictionary_id_en", "anki_settings_xx", "bundled_dictionaries_installed", "bundled_dictionaries_declined",
        "bundled_dictionaries_declined_checked", "bundled_dictionaries_records", "bundled_dictionaries_repair",
        "bundled_dictionaries_paused_for",
        "index_texts_decoded", "installed_languages_filled", "update_last_check", "dictionary_reset_attempts",
        "dictionary_reset_gave_up", "dictionary_reset_gave_up_told", "dictionary_imports_cancelled",
        "dictionary_imports_stopped", "languages_first_run", "some_future_key",
    )

    @Test
    fun `every page setting belongs to its page`() {
        for ((section, keys) in sections) {
            keys.forEach { assertThat(SettingsKeys.sectionOf(it)).isEqualTo(section) }
        }
    }

    @Test
    fun `a page reset clears only its own keys`() {
        val all = sections.values.flatten() + globalOnly + kept
        for ((section, keys) in sections) {
            assertThat(all.filter { SettingsKeys.resets(it, setOf(section), everything = false) }).containsExactlyElementsIn(keys)
        }
    }

    @Test
    fun `the full reset also clears announcements and hints but keeps dictionaries and app state`() {
        val all = sections.values.flatten() + globalOnly + kept
        val cleared = all.filter { SettingsKeys.resets(it, SettingsSection.entries.toSet(), everything = true) }
        assertThat(cleared).containsExactlyElementsIn(sections.values.flatten() + globalOnly)
    }

    @Test
    fun `the full reset clears every setting a backup holds`() {
        val all = sections.values.flatten() + globalOnly + kept
        val backedUp = all.filter { BackupPreferences.sectionOf(it) != null && it !in languages }
        assertThat(backedUp).isNotEmpty()
        backedUp.forEach { assertThat(SettingsKeys.resets(it, SettingsSection.entries.toSet(), everything = true)).isTrue() }
    }

    @Test
    fun `a language's keys carry its code, Japanese's none`() {
        assertThat(SettingsKeys.languageOf("anki_settings")).isEqualTo(Language.JAPANESE)
        assertThat(SettingsKeys.languageOf("anki_settings_en")).isEqualTo(Language.ENGLISH)
        assertThat(SettingsKeys.languageOf("popup_font_en")).isEqualTo(Language.ENGLISH)
        assertThat(SettingsKeys.languageOf("popup_font_all_text_en")).isEqualTo(Language.ENGLISH)
        assertThat(SettingsKeys.languageOf("popup_font_size")).isNull()
        assertThat(SettingsKeys.languageOf("lookup_max_results")).isNull()
        assertThat(SettingsKeys.languageOf("language_script_zh")).isEqualTo(Language.CHINESE)
        assertThat(SettingsKeys.languageOf("anki_settings_xx")).isNull()
    }

    @Test
    fun `a page reset for a language clears the shared keys and that language's`() {
        val lookup = sections.getValue(SettingsSection.LOOKUP)
        fun cleared(language: Language) =
            lookup.filter { SettingsKeys.resets(it, setOf(SettingsSection.LOOKUP), everything = false, language = language) }
        assertThat(cleared(Language.ENGLISH))
            .containsExactly(
                "lookup_max_results", "lookup_romaji", "lookup_scan_length_en", "lookup_single_kanji_en",
                "lookup_merge_variants_en", "lookup_text_replacements_en",
            )
        assertThat(cleared(Language.JAPANESE))
            .containsExactly(
                "lookup_scan_length", "lookup_max_results", "lookup_romaji", "lookup_single_kanji",
                "lookup_merge_variants", "lookup_text_replacements",
            )
        assertThat(cleared(Language.CHINESE)).containsExactly("lookup_max_results", "lookup_romaji")
    }

    @Test
    fun `the script set on the Languages screen goes with the languages in a backup and only the full reset clears it`() {
        for (key in listOf("language_script_zh", "language_fixed_script_zh")) {
            assertThat(SettingsKeys.sectionOf(key)).isNull()
            assertThat(SettingsKeys.resets(key, setOf(SettingsSection.LOOKUP), everything = false, language = Language.CHINESE)).isFalse()
            assertThat(SettingsKeys.resets(key, SettingsSection.entries.toSet(), everything = true)).isTrue()
            assertThat(BackupPreferences.sectionOf(key)).isEqualTo(BackupSection.GENERAL)
        }
        assertThat(SettingsKeys.onLanguagesScreen("language_active")).isFalse()
    }

    @Test
    fun `crop area memory toggle is backed up while device coordinates are only reset`() {
        assertThat(BackupPreferences.sectionOf("anki_remember_crop_area")).isEqualTo(BackupSection.ANKI)
        assertThat(BackupPreferences.sectionOf("anki_crop_portrait")).isNull()
        assertThat(BackupPreferences.sectionOf("anki_crop_landscape")).isNull()
        assertThat(BackupPreferences.sectionOf("popup_hide_outside_tap")).isEqualTo(BackupSection.POPUP)
        assertThat(BackupPreferences.sectionOf("popup_video_auto_pause")).isEqualTo(BackupSection.POPUP)
        assertThat(BackupPreferences.sectionOf("popup_video_auto_resume")).isEqualTo(BackupSection.POPUP)
        assertThat(BackupPreferences.sectionOf(OverlaySettingsRepository.VIDEO_AUTO_RESUME_TOUCHED_KEY)).isNull()
        assertThat(SettingsKeys.languageOf("anki_remember_crop_area")).isNull()
    }
}
