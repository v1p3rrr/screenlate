package com.vpr.screenlate.anki

import com.vpr.screenlate.core.anki.naminori.NaminoriDeck
import com.vpr.screenlate.core.common.Language
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What AnkiDroid and Naminori answered last while the app runs: the Flashcards screen opens with it, dimmed
 * until re-checked, instead of an empty screen that fills a moment later.
 */
@Singleton
class AnkiConnectionCache @Inject constructor() {
    val last = ConcurrentHashMap<Language, AnkiScreenState>()
    val naminoriDecks = MutableStateFlow<List<NaminoriDeck>>(emptyList())
}
