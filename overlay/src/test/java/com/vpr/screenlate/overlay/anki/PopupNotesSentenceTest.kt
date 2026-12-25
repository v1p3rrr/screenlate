package com.vpr.screenlate.overlay.anki

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.anki.note.FieldTemplate
import com.vpr.screenlate.core.anki.note.Sentence
import com.vpr.screenlate.overlay.translate.PopupTranslationSession
import org.junit.Test

class PopupNotesSentenceTest {

    @Test
    fun putSentenceValuesPopulatesAndEscapesSentenceAndClozeFields() {
        val values = mutableMapOf<String, String>()
        putSentenceValues(Sentence("A < ", "cat & dog", " > B"), values)
        assertThat(values["sentence"]).isEqualTo("A &lt; cat &amp; dog &gt; B")
        assertThat(values["cloze-prefix"]).isEqualTo("A &lt; ")
        assertThat(values["cloze-body"]).isEqualTo("cat &amp; dog")
        assertThat(values["cloze-suffix"]).isEqualTo(" &gt; B")

        val empty = mutableMapOf<String, String>()
        putSentenceValues(null, empty)
        assertThat(empty).isEmpty()
    }

    @Test
    fun duplicateSentenceScopeActivatesOnlyForSentenceDependentFirstFieldMarkers() {
        val sentence = Sentence("I like ", "cats", ".")
        assertThat(duplicateSentenceScope(setOf("expression"), sentence)).isNull()
        assertThat(duplicateSentenceScope(setOf("expression", "reading"), sentence)).isNull()
        assertThat(duplicateSentenceScope(setOf("sentence"), sentence)).isEqualTo("I like cats.")
        assertThat(duplicateSentenceScope(setOf("cloze-body"), sentence)).isEqualTo("I like cats.")
        assertThat(duplicateSentenceScope(setOf("sentence-furigana"), sentence)).isEqualTo("I like cats.")
        assertThat(duplicateSentenceScope(setOf(FieldTemplate.SENTENCE_TRANSLATION), sentence)).isEqualTo("I like cats.")
        assertThat(duplicateSentenceScope(setOf("sentence"), null)).isEqualTo("")
    }

    @Test
    fun cachedTranslationCheckSkipsNetworkLookupWhenUncachedAndUsesExactCacheWhenPresent() {
        val session = PopupTranslationSession()
        val sentence1 = Sentence("First ", "word", ".")
        val sentence2 = Sentence("Second ", "word", ".")
        session.setTranslation(sentence1.text, "Первое слово.")

        val uncached = cachedTranslationForDuplicateCheck(
            markers = setOf(FieldTemplate.SENTENCE_TRANSLATION),
            sentence = sentence2,
            lookupCached = session::getTranslation,
        )
        assertThat(uncached.skipDuplicateCheck).isTrue()
        assertThat(uncached.cachedTranslation).isNull()

        val cached = cachedTranslationForDuplicateCheck(
            markers = setOf(FieldTemplate.SENTENCE_TRANSLATION),
            sentence = sentence1,
            lookupCached = session::getTranslation,
        )
        assertThat(cached.skipDuplicateCheck).isFalse()
        assertThat(cached.cachedTranslation).isEqualTo("Первое слово.")

        val nonTranslationMarker = cachedTranslationForDuplicateCheck(
            markers = setOf("sentence"),
            sentence = sentence2,
            lookupCached = session::getTranslation,
        )
        assertThat(nonTranslationMarker.skipDuplicateCheck).isFalse()
        assertThat(nonTranslationMarker.cachedTranslation).isNull()
    }

    @Test
    fun lateScopedNoteStateDoesNotOverwriteEditedSentencePopup() {
        val sentence1 = Sentence("First ", "cat", ".")
        val sentence2 = Sentence("Second ", "cat", ".")
        // Unscoped (e.g. expression-keyed) notes still apply regardless of sentence edits.
        assertThat(shouldApplyScopedNoteState(null, sentence2)).isTrue()
        // Sentence-scoped notes apply only while the popup still shows the same sentence.
        assertThat(shouldApplyScopedNoteState(sentence1.text, sentence1)).isTrue()
        assertThat(shouldApplyScopedNoteState(sentence1.text, sentence2)).isFalse()
        assertThat(shouldApplyScopedNoteState(sentence1.text, null)).isFalse()
    }
}
