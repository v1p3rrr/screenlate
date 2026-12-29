package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.cached
import com.vpr.screenlate.core.common.settings.preferenceKey
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Text of the lookup page (popup and search screen). The font, its scope, the custom CSS and the pronunciation colors
 * belong to a language; the other settings are shared by every language.
 *
 * @property fontId the installed font to use; null for the phone's font for the language.
 * @property fontForAllText whether the installed font applies to all text; otherwise only to the language's script,
 *   and Latin and Cyrillic keep the default font.
 * @property fontSize base text size in CSS pixels.
 * @property textWeight CSS weight of normal text, [NORMAL_WEIGHT] to [MAX_WEIGHT] in steps of 100; bold text stays at
 *   least as heavy. It follows [fontForAllText]: all text when that is on, otherwise only the language's script.
 * @property letterThickness an outline that thickens letters, 0 (none) to [MAX_THICKNESS] steps of [STROKE_PER_STEP];
 *   the same scope as [textWeight].
 * @property customCss the user's CSS, applied after the dictionaries' styles.
 * @property copyDefinitions a copy button next to each dictionary's name in an entry copies its definitions.
 * @property copyMode what that button copies.
 * @property pronunciationColors colors the word by its pronunciation where the language has such colors: Japanese by
 *   pitch accent type, Chinese pinyin by tone.
 */
data class PopupAppearance(
    val fontId: String? = null,
    val fontForAllText: Boolean = false,
    val fontSize: Int = DEFAULT_FONT_SIZE,
    val textWeight: Int = NORMAL_WEIGHT,
    val letterThickness: Int = 0,
    val customCss: String = "",
    val copyDefinitions: Boolean = false,
    val copyMode: DefinitionCopyMode = DefinitionCopyMode.ALL,
    val pronunciationColors: Boolean = false,
    val externalGoogleImages: Boolean = false,
    val externalJpdb: Boolean = false,
    val externalNadeshiko: Boolean = false,
    val externalImmersionKit: Boolean = false,
    val collapsedDictionaries: Set<String> = emptySet(),
    val tapLookup: Boolean = true,
) {
    companion object {
        const val DEFAULT_FONT_SIZE = 15
        const val MIN_FONT_SIZE = 10
        const val MAX_FONT_SIZE = 28
        const val NORMAL_WEIGHT = 400
        const val MAX_WEIGHT = 700
        const val WEIGHT_STEP = 100
        const val MAX_THICKNESS = 5

        /** Outline width per thickness step, in em. */
        const val STROKE_PER_STEP = 0.01

        /** [weight] as one of the offered steps. */
        fun textWeight(weight: Int): Int =
            ((weight.toFloat() / WEIGHT_STEP).roundToInt() * WEIGHT_STEP).coerceIn(NORMAL_WEIGHT, MAX_WEIGHT)

        fun letterThickness(thickness: Int): Int = thickness.coerceIn(0, MAX_THICKNESS)
    }
}

/** What a dictionary's copy button puts on the clipboard; [id] is the page's name for it (`definition.js`). */
enum class DefinitionCopyMode(val id: String) {
    /** Everything the dictionary shows, formatted, with plain text for apps that paste only text. */
    ALL("all"),

    /** The numbered meanings as plain text, without examples, notes and references where they can be told apart. */
    MEANINGS("meanings"),

    /** Raw dictionary HTML copied as plain text for pasting directly into Anki fields. */
    HTML("html"),
    ;

    companion object {
        fun of(id: String?): DefinitionCopyMode = entries.firstOrNull { it.id == id } ?: ALL
    }
}

@Singleton
class PopupAppearanceRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private data class LanguageKeys(
        val font: Preferences.Key<String>,
        val fontAllText: Preferences.Key<Boolean>,
        val customCss: Preferences.Key<String>,
        val pronunciationColors: Preferences.Key<Boolean>,
    )

    private data class RawPopupAppearance(
        val fontId: String?,
        val fontForAllText: Boolean?,
        val fontSize: Int?,
        val textWeight: Int?,
        val letterThickness: Int?,
        val customCss: String?,
        val copyDefinitions: Boolean?,
        val copyMode: String?,
        val pronunciationColors: Boolean?,
        val externalGoogleImages: Boolean?,
        val externalJpdb: Boolean?,
        val externalNadeshiko: Boolean?,
        val externalImmersionKit: Boolean?,
        val collapsedDictionaries: Set<String>?,
        val tapLookup: Boolean?,
    )

    private fun readRaw(prefs: Preferences, keys: LanguageKeys) = RawPopupAppearance(
        fontId = prefs[keys.font],
        fontForAllText = prefs[keys.fontAllText],
        fontSize = prefs[FONT_SIZE],
        textWeight = prefs[TEXT_WEIGHT],
        letterThickness = prefs[LETTER_THICKNESS],
        customCss = prefs[keys.customCss],
        copyDefinitions = prefs[COPY_DEFINITIONS],
        copyMode = prefs[COPY_MODE],
        pronunciationColors = prefs[keys.pronunciationColors],
        externalGoogleImages = prefs[EXTERNAL_GOOGLE_IMAGES],
        externalJpdb = prefs[EXTERNAL_JPDB],
        externalNadeshiko = prefs[EXTERNAL_NADESHIKO],
        externalImmersionKit = prefs[EXTERNAL_IMMERSION_KIT],
        collapsedDictionaries = prefs[COLLAPSED_DICTIONARIES],
        tapLookup = prefs[TAP_LOOKUP],
    )

    private fun decodeRaw(raw: RawPopupAppearance): PopupAppearance =
        PopupAppearance(
            fontId = raw.fontId?.takeIf { it.isNotEmpty() },
            fontForAllText = raw.fontForAllText ?: false,
            // A restored backup may hold a size outside this version's range.
            fontSize = (raw.fontSize ?: PopupAppearance.DEFAULT_FONT_SIZE)
                .coerceIn(PopupAppearance.MIN_FONT_SIZE, PopupAppearance.MAX_FONT_SIZE),
            textWeight = PopupAppearance.textWeight(raw.textWeight ?: PopupAppearance.NORMAL_WEIGHT),
            letterThickness = PopupAppearance.letterThickness(raw.letterThickness ?: 0),
            customCss = raw.customCss.orEmpty(),
            copyDefinitions = raw.copyDefinitions ?: false,
            copyMode = DefinitionCopyMode.of(raw.copyMode),
            pronunciationColors = raw.pronunciationColors ?: false,
            externalGoogleImages = raw.externalGoogleImages ?: false,
            externalJpdb = raw.externalJpdb ?: false,
            externalNadeshiko = raw.externalNadeshiko ?: false,
            externalImmersionKit = raw.externalImmersionKit ?: false,
            collapsedDictionaries = raw.collapsedDictionaries.orEmpty(),
            tapLookup = raw.tapLookup ?: true,
        )

    private fun read(prefs: Preferences, keys: LanguageKeys): PopupAppearance = decodeRaw(readRaw(prefs, keys))

    /** The page's appearance for text in [language]. */
    fun appearance(language: Language): Flow<PopupAppearance> {
        val keys = keysFor(language)
        return dataStore.data
            .map { readRaw(it, keys) }
            .distinctUntilChanged()
            .map(::decodeRaw)
            .distinctUntilChanged()
    }

    /** The appearance as last read, for a screen's first frame; null before the first read. */
    fun cachedAppearance(language: Language): PopupAppearance? {
        val keys = keysFor(language)
        return dataStore.cached { read(it, keys) }
    }

    /** The text size every language shares. */
    suspend fun fontSize(): Int = appearance(Language.JAPANESE).first().fontSize

    suspend fun setCopyDefinitions(enabled: Boolean) {
        dataStore.edit { it[COPY_DEFINITIONS] = enabled }
    }

    suspend fun setCopyMode(mode: DefinitionCopyMode) {
        dataStore.edit { it[COPY_MODE] = mode.id }
    }

    suspend fun setFont(language: Language, id: String?) {
        dataStore.edit { it[keysFor(language).font] = id.orEmpty() }
    }

    /** Clears [fontId] from every language that currently selects it in one atomic edit. */
    suspend fun clearFont(fontId: String) {
        dataStore.edit { prefs ->
            for (language in Language.entries) {
                val key = keysFor(language).font
                if (prefs[key] == fontId) prefs[key] = ""
            }
        }
    }

    suspend fun setFontForAllText(language: Language, enabled: Boolean) {
        dataStore.edit { it[keysFor(language).fontAllText] = enabled }
    }

    suspend fun setFontSize(size: Int) {
        dataStore.edit {
            it[FONT_SIZE] = size.coerceIn(PopupAppearance.MIN_FONT_SIZE, PopupAppearance.MAX_FONT_SIZE)
        }
    }

    suspend fun setTextWeight(weight: Int) {
        dataStore.edit { it[TEXT_WEIGHT] = PopupAppearance.textWeight(weight) }
    }

    suspend fun setLetterThickness(thickness: Int) {
        dataStore.edit { it[LETTER_THICKNESS] = PopupAppearance.letterThickness(thickness) }
    }

    suspend fun setPronunciationColors(language: Language, enabled: Boolean) {
        dataStore.edit { it[keysFor(language).pronunciationColors] = enabled }
    }

    suspend fun setExternalGoogleImages(enabled: Boolean) {
        dataStore.edit { it[EXTERNAL_GOOGLE_IMAGES] = enabled }
    }

    suspend fun setExternalJpdb(enabled: Boolean) {
        dataStore.edit { it[EXTERNAL_JPDB] = enabled }
    }

    suspend fun setExternalNadeshiko(enabled: Boolean) {
        dataStore.edit { it[EXTERNAL_NADESHIKO] = enabled }
    }

    suspend fun setExternalImmersionKit(enabled: Boolean) {
        dataStore.edit { it[EXTERNAL_IMMERSION_KIT] = enabled }
    }

    suspend fun setTapLookup(enabled: Boolean) {
        dataStore.edit { it[TAP_LOOKUP] = enabled }
    }

    suspend fun setCustomCss(language: Language, css: String) {
        // Empty is the default: a reset's pending save then leaves no key behind.
        val key = keysFor(language).customCss
        dataStore.edit { if (css.isEmpty()) it.remove(key) else it[key] = css }
    }

    suspend fun setDictionaryCollapsed(dictionary: String, collapsed: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[COLLAPSED_DICTIONARIES].orEmpty()
            val updated = if (collapsed) current + dictionary else current - dictionary
            if (updated.isEmpty()) prefs.remove(COLLAPSED_DICTIONARIES) else prefs[COLLAPSED_DICTIONARIES] = updated
        }
    }

    private companion object {
        val LANGUAGE_KEYS = ConcurrentHashMap<Language, LanguageKeys>()

        fun keysFor(language: Language): LanguageKeys = LANGUAGE_KEYS.computeIfAbsent(language) {
            LanguageKeys(
                font = stringPreferencesKey(it.preferenceKey("popup_font")),
                fontAllText = booleanPreferencesKey(it.preferenceKey("popup_font_all_text")),
                customCss = stringPreferencesKey(it.preferenceKey("popup_custom_css")),
                pronunciationColors = booleanPreferencesKey(it.preferenceKey("popup_pronunciation_colors")),
            )
        }

        val FONT_SIZE = intPreferencesKey("popup_font_size")
        val TEXT_WEIGHT = intPreferencesKey("popup_text_weight")
        val LETTER_THICKNESS = intPreferencesKey("popup_letter_thickness")
        val COPY_DEFINITIONS = booleanPreferencesKey("popup_copy_definitions")
        val COPY_MODE = stringPreferencesKey("popup_copy_mode")
        val EXTERNAL_GOOGLE_IMAGES = booleanPreferencesKey("popup_external_google_images")
        val EXTERNAL_JPDB = booleanPreferencesKey("popup_external_jpdb")
        val EXTERNAL_NADESHIKO = booleanPreferencesKey("popup_external_nadeshiko")
        val EXTERNAL_IMMERSION_KIT = booleanPreferencesKey("popup_external_immersion_kit")
        val COLLAPSED_DICTIONARIES = stringSetPreferencesKey("popup_collapsed_dictionaries")
        val TAP_LOOKUP = booleanPreferencesKey("popup_tap_lookup")
    }
}
