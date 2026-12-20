package com.vpr.screenlate.overlay.translate

import com.vpr.screenlate.core.translate.TranslationService

/** Manual translation source chosen from the popup translation menu. */
sealed interface TranslationChoice {
    data class Standard(val service: TranslationService) : TranslationChoice
    data object Ai : TranslationChoice
}

/**
 * Transient translation choices and cached translations scoped to a single popup session.
 *
 * Any visible popup translation (automatic or manually chosen, standard or AI) is stored here
 * so Anki notes created during this session reuse it with zero additional network calls.
 * Dismissing the popup or starting a new scan clears the session back to automatic cascade.
 */
class PopupTranslationSession {
    /** The manually chosen translation source for this session, or null for automatic cascade. */
    var chosenService: TranslationChoice? = null

    private val translations = mutableMapOf<String, String>()

    /** Records an active visible translation for [sentence]. */
    fun setTranslation(sentence: String, translation: String) {
        translations[sentence] = translation
    }

    /** Returns the visible translation recorded for [sentence], if any. */
    fun getTranslation(sentence: String): String? = translations[sentence]

    /** Clears recorded translations while keeping the user's [chosenService] intact. */
    fun clearTranslations() {
        translations.clear()
    }

    /** Resets the session back to defaults (automatic cascade and empty cache). */
    fun clear() {
        chosenService = null
        translations.clear()
    }
}
