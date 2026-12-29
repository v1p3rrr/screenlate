package com.vpr.screenlate.settings

import android.graphics.Typeface
import com.vpr.screenlate.core.common.Language
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Typefaces the Popup settings built, kept while the app runs: reading a font file takes a moment, so the font list
 * and the preview open in their fonts at once, and a slider move does not read the phone's font again.
 */
@Singleton
class PopupTypefaces @Inject constructor() {
    /** By font key (mtime-validated on IO) and weight; see [PopupAppearanceViewModel]. */
    val byKey = ConcurrentHashMap<String, Typeface>()

    /** Most recent typeface per `(language, fontId, weight)` for main-thread initial values without disk `stat()`. */
    val latestByFont = ConcurrentHashMap<Triple<Language, String?, Int>, Typeface>()

    /** Whether the phone declares no font for a language; a language not yet checked is missing from the map. */
    val systemFontMissing = ConcurrentHashMap<Language, Boolean>()
}
