package com.vpr.screenlate.search

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.common.Language
import com.vpr.screenlate.core.common.settings.LanguageProfilesState
import org.junit.Test

class SearchLanguageSelectionTest {
    @Test
    fun `a fresh search follows the active language and a turned on override is local to Search`() {
        val state = LanguageProfilesState(listOf(Language.JAPANESE, Language.ENGLISH), Language.JAPANESE)
        assertThat(searchLanguage(state, null)).isEqualTo(Language.JAPANESE)
        assertThat(searchLanguage(state, Language.ENGLISH)).isEqualTo(Language.ENGLISH)
        assertThat(state.active).isEqualTo(Language.JAPANESE)
        assertThat(searchLanguage(state.copy(active = Language.ENGLISH), null)).isEqualTo(Language.ENGLISH)
        assertThat(searchLanguage(state.copy(turnedOn = listOf(Language.JAPANESE)), Language.ENGLISH))
            .isEqualTo(Language.JAPANESE)
    }
}
