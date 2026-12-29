package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PopupAppearanceRepositoryTest {

    private class MemoryDataStore : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private val store = MemoryDataStore()
    private val repository = PopupAppearanceRepository(store)

    @Test
    fun `the font, its scope and the CSS belong to a language, the sizes are shared`() = runTest {
        repository.setFont(Language.ENGLISH, "lora")
        repository.setFontForAllText(Language.ENGLISH, true)
        repository.setCustomCss(Language.ENGLISH, "body { color: red }")
        repository.setFontSize(18)
        repository.setTextWeight(600)

        val english = repository.appearance(Language.ENGLISH).first()
        assertThat(english.fontId).isEqualTo("lora")
        assertThat(english.fontForAllText).isTrue()
        assertThat(english.customCss).isEqualTo("body { color: red }")
        val japanese = repository.appearance(Language.JAPANESE).first()
        assertThat(japanese.fontId).isNull()
        assertThat(japanese.fontForAllText).isFalse()
        assertThat(japanese.customCss).isEmpty()
        assertThat(japanese.fontSize).isEqualTo(18)
        assertThat(japanese.textWeight).isEqualTo(600)
        assertThat(repository.fontSize()).isEqualTo(18)
    }

    @Test
    fun `pronunciation colors are off by default and belong to a language`() = runTest {
        assertThat(repository.appearance(Language.JAPANESE).first().pronunciationColors).isFalse()

        repository.setPronunciationColors(Language.JAPANESE, true)

        assertThat(repository.appearance(Language.JAPANESE).first().pronunciationColors).isTrue()
        assertThat(repository.appearance(Language.ENGLISH).first().pronunciationColors).isFalse()
        assertThat(store.state.value.asMap().keys.map { it.name }).containsExactly("popup_pronunciation_colors")
    }

    @Test
    fun `Japanese keeps the keys it had before languages were added`() = runTest {
        repository.setFont(Language.JAPANESE, "noto")
        repository.setCustomCss(Language.JAPANESE, "a {}")
        repository.setCustomCss(Language.ENGLISH, "b {}")
        assertThat(store.state.value.asMap().keys.map { it.name })
            .containsExactly("popup_font", "popup_custom_css", "popup_custom_css_en")
    }

    @Test
    fun `external links are off by default and can be toggled`() = runTest {
        val initial = repository.appearance(Language.JAPANESE).first()
        assertThat(initial.externalGoogleImages).isFalse()
        assertThat(initial.externalJpdb).isFalse()
        assertThat(initial.externalNadeshiko).isFalse()
        assertThat(initial.externalImmersionKit).isFalse()

        repository.setExternalGoogleImages(true)
        repository.setExternalJpdb(true)
        repository.setExternalNadeshiko(true)
        repository.setExternalImmersionKit(true)

        val updated = repository.appearance(Language.JAPANESE).first()
        assertThat(updated.externalGoogleImages).isTrue()
        assertThat(updated.externalJpdb).isTrue()
        assertThat(updated.externalNadeshiko).isTrue()
        assertThat(updated.externalImmersionKit).isTrue()
    }

    @Test
    fun `tap lookup is on by default and can be toggled`() = runTest {
        val initial = repository.appearance(Language.JAPANESE).first()
        assertThat(initial.tapLookup).isTrue()

        repository.setTapLookup(false)

        val updated = repository.appearance(Language.JAPANESE).first()
        assertThat(updated.tapLookup).isFalse()
        assertThat(store.state.value.asMap().keys.map { it.name }).contains("popup_tap_lookup")
    }

    @Test
    fun `clearFont removes the deleted font from every matching language in one atomic edit`() = runTest {
        repository.setFont(Language.JAPANESE, "shared")
        repository.setFont(Language.ENGLISH, "shared")
        repository.setFont(Language.KOREAN, "other")

        repository.clearFont("shared")

        assertThat(repository.appearance(Language.JAPANESE).first().fontId).isNull()
        assertThat(repository.appearance(Language.ENGLISH).first().fontId).isNull()
        assertThat(repository.appearance(Language.KOREAN).first().fontId).isEqualTo("other")
    }
}
