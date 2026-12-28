package com.vpr.screenlate.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.vpr.screenlate.backup.BackupChoiceStore
import com.vpr.screenlate.backup.BackupManager
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.anki.AnkiNotes
import com.vpr.screenlate.core.anki.audio.AudioSettingsRepository
import com.vpr.screenlate.core.anki.naminori.InMemoryNaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriSecretStore
import com.vpr.screenlate.core.anki.naminori.NaminoriStatusCache
import com.vpr.screenlate.core.anki.settings.AnkiSettingsRepository
import com.vpr.screenlate.core.anki.settings.CropAreaRepository
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.preferenceKey
import com.vpr.screenlate.core.ocr.model.OcrModelChoices
import com.vpr.screenlate.core.translate.TranslationSettingsRepository
import com.vpr.screenlate.overlay.BubbleKeepAliveService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings pages with their own reset. */
enum class SettingsSection { BUBBLE, RECOGNITION, LOOKUP, ANKI, AUDIO, POPUP, TRANSLATION, AI, APPEARANCE, BACKGROUND }

/**
 * Returns settings to their defaults by removing the stored values. The dictionaries, the bundled dictionary
 * bookkeeping, migrations, the turned-on languages and the interface language (kept by Android, not here) are never
 * touched.
 */
@Singleton
class SettingsReset internal constructor(
    private val context: Context,
    private val dataStore: DataStore<Preferences>,
    private val eInkSizes: EInkSizes,
    private val audioSettings: AudioSettingsRepository,
    private val aiSecretStore: AiSecretStore,
    private val aiService: AiService,
    private val naminoriSecretStore: NaminoriSecretStore = InMemoryNaminoriSecretStore(),
    private val naminoriStatusCache: NaminoriStatusCache = NaminoriStatusCache(),
    private val invalidateAnkiNotes: () -> Unit = {},
    private val runWhenBackupIdle: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        dataStore: DataStore<Preferences>,
        eInkSizes: EInkSizes,
        audioSettings: AudioSettingsRepository,
        aiSecretStore: AiSecretStore,
        aiService: AiService,
        naminoriSecretStore: NaminoriSecretStore,
        naminoriStatusCache: NaminoriStatusCache,
        ankiNotes: AnkiNotes,
        backupManager: BackupManager,
    ) : this(
        context = context,
        dataStore = dataStore,
        eInkSizes = eInkSizes,
        audioSettings = audioSettings,
        aiSecretStore = aiSecretStore,
        aiService = aiService,
        naminoriSecretStore = naminoriSecretStore,
        naminoriStatusCache = naminoriStatusCache,
        invalidateAnkiNotes = ankiNotes::invalidateNaminori,
        runWhenBackupIdle = backupManager::runWhenIdle,
    )
    /** Every section of every language, update announcements and the one-time hints. */
    suspend fun resetAll() = reset(SettingsSection.entries.toSet(), everything = true, language = null)

    /** The page's shared settings and [language]'s own; other languages keep theirs. */
    suspend fun reset(section: SettingsSection, language: Language? = null) =
        reset(setOf(section), everything = false, language = language)

    private suspend fun reset(sections: Set<SettingsSection>, everything: Boolean, language: Language?) = runWhenBackupIdle {
        // E-ink mode goes off the way its switch turns it off: the sizes it made larger come back.
        if (SettingsSection.APPEARANCE in sections) eInkSizes.restore()
        dataStore.edit { prefs ->
            val bubbleColorKeys = if (SettingsSection.APPEARANCE in sections) {
                setOf("overlay_bubble_use_app_color", "overlay_bubble_custom_color")
            } else {
                emptySet()
            }
            prefs.asMap().keys
                .filter { it.name in bubbleColorKeys || SettingsKeys.resets(it.name, sections, everything, language) }
                .forEach { prefs.remove(it) }
        }
        // The shared audio settings are stored with Japanese's sources, which stay when another language is reset.
        if (SettingsSection.AUDIO in sections && language != null && language != Language.JAPANESE) audioSettings.resetShared()
        // As the switch does: the running service stops it too, but the system may have restarted the notification
        // without the service.
        if (SettingsSection.BACKGROUND in sections) BubbleKeepAliveService.keepAlive(context, false)
        if (SettingsSection.AI in sections) {
            withContext(Dispatchers.IO) { aiSecretStore.clearAll() }
            aiService.invalidateCache()
        }
        if (SettingsSection.ANKI in sections && (language == null || language == Language.JAPANESE)) {
            withContext(Dispatchers.IO) { naminoriSecretStore.clearToken() }
            naminoriStatusCache.invalidateAll()
            invalidateAnkiNotes()
        }
    }
}

/** Whether the popup starts with the recognized text: set on the Popup page, kept under its old bubble key. */
const val SHOW_SOURCE_TEXT_KEY = "overlay_show_source_text"

/** Which reset clears a stored preference key. */
object SettingsKeys {
    /** Kept in the settings file but changed only on the About page or once by the app itself. */
    private val globalOnly = setOf(
        "update_announce",
        "update_announced_tag",
        "e_ink_hint_seen",
        "background_tip_seen",
        "onboarding_sentence_audio_seen",
        "notification_permission_asked",
        "accessibility_agreed",
        "offline_mode",
        "download_source",
    ) + BackupChoiceStore.KEYS

    /**
     * Names of the keys whose value belongs to a language: Japanese's key carries the name alone, another language's
     * adds its code (see [preferenceKey]).
     */
    private val perLanguage = setOf(
        "lookup_scan_length",
        "lookup_single_kanji",
        "lookup_merge_variants",
        "lookup_text_replacements",
        "language_script",
        "language_fixed_script",
        "popup_font",
        "popup_font_all_text",
        "popup_custom_css",
        "popup_pronunciation_colors",
        "anki_settings",
        "audio_settings",
        "audio_sources_chosen",
        "sort_dictionary_id",
        OcrModelChoices.KEY,
    )

    /** The bubble's stored keys that the Text recognition page sets. */
    private val recognitionKeys = setOf(
        "overlay_text_source",
        "overlay_small_text",
        "overlay_ocr_engines",
        "overlay_ocr_saving",
        "overlay_multi_window_capture",
    )

    /** Shared screenshot crop memory and last-saved note keys belonging to the Anki settings page. */
    private val sharedAnkiKeys = setOf(
        CropAreaRepository.REMEMBER_AREA_KEY,
        CropAreaRepository.PORTRAIT_KEY,
        CropAreaRepository.LANDSCAPE_KEY,
        AnkiSettingsRepository.LAST_SAVED_NOTE_JSON_KEY,
        AnkiSettingsRepository.LAST_SAVED_NOTE_LEGACY_KEY,
    )

    /** Per-language keys set on the Languages screen, which has no reset of its own: only the full reset clears them. */
    private val languagesScreen = setOf("language_script", "language_fixed_script")

    /** Whether [key] is a language's setting on the Languages screen ([languagesScreen]). */
    fun onLanguagesScreen(key: String): Boolean =
        languagesScreen.any { name -> Language.entries.any { it.preferenceKey(name) == key } }

    /** The language a key's value belongs to; null for a value every language shares. */
    fun languageOf(key: String): Language? =
        perLanguage.firstNotNullOfOrNull { name -> Language.entries.firstOrNull { it.preferenceKey(name) == key } }

    /** The page a key belongs to; null for keys no page resets. */
    fun sectionOf(key: String): SettingsSection? = when {
        key == "overlay_keep_alive" -> SettingsSection.BACKGROUND
        key == SHOW_SOURCE_TEXT_KEY -> SettingsSection.POPUP
        key in recognitionKeys || key.startsWith(OcrModelChoices.KEY) -> SettingsSection.RECOGNITION
        key.startsWith("overlay_") -> SettingsSection.BUBBLE
        key.startsWith("lookup_") -> SettingsSection.LOOKUP
        key in sharedAnkiKeys || (languageOf(key) != null && key.startsWith("anki_settings")) -> SettingsSection.ANKI
        key.startsWith("audio_") || key.startsWith("sentence_") -> SettingsSection.AUDIO
        key.startsWith("popup_") -> SettingsSection.POPUP
        key.startsWith(TranslationSettingsRepository.KEY_PREFIX) -> SettingsSection.TRANSLATION
        key.startsWith(AiSettingsRepository.KEY_PREFIX) -> SettingsSection.AI
        key == "theme_mode" || key.startsWith("theme_color") || key == "e_ink" -> SettingsSection.APPEARANCE
        // What e-ink's "Make larger" changed goes with the size it belongs to, so turning e-ink off later does not
        // change a size that was reset.
        key.startsWith("e_ink_bubble_") -> SettingsSection.BUBBLE
        key.startsWith("e_ink_font_") -> SettingsSection.POPUP
        else -> null
    }

    /** Whether a reset of [sections] clears [key]; with a [language], other languages' values stay. */
    fun resets(key: String, sections: Set<SettingsSection>, everything: Boolean, language: Language? = null): Boolean {
        if (everything && (key in globalOnly || onLanguagesScreen(key))) return true
        if (sectionOf(key) !in sections) return false
        val owner = languageOf(key)
        return language == null || owner == null || owner == language
    }
}
