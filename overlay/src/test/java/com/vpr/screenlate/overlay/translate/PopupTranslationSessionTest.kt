package com.vpr.screenlate.overlay.translate

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.core.translate.TranslationService
import org.junit.Test

class PopupTranslationSessionTest {

    private val session = PopupTranslationSession()

    @Test
    fun `default session has no chosen service and no cached translations`() {
        assertThat(session.chosenService).isNull()
        assertThat(session.getTranslation("Hello")).isNull()
    }

    @Test
    fun `chosen service persists and updates across standard and AI choices`() {
        session.chosenService = TranslationChoice.Standard(TranslationService.BING)
        assertThat(session.chosenService).isEqualTo(TranslationChoice.Standard(TranslationService.BING))

        session.chosenService = TranslationChoice.Ai
        assertThat(session.chosenService).isEqualTo(TranslationChoice.Ai)

        session.chosenService = TranslationChoice.Standard(TranslationService.GOOGLE)
        assertThat(session.chosenService).isEqualTo(TranslationChoice.Standard(TranslationService.GOOGLE))
    }

    @Test
    fun `stored translation is retrieved for matching sentence`() {
        session.setTranslation("今日は。", "Hello.")
        assertThat(session.getTranslation("今日は。")).isEqualTo("Hello.")
        assertThat(session.getTranslation("さようなら。")).isNull()
    }

    @Test
    fun `distinct sentences maintain distinct translations`() {
        session.setTranslation("一", "One")
        session.setTranslation("二", "Two")

        assertThat(session.getTranslation("一")).isEqualTo("One")
        assertThat(session.getTranslation("二")).isEqualTo("Two")
    }

    @Test
    fun `clear resets chosen service and clears all translations`() {
        session.chosenService = TranslationChoice.Ai
        session.setTranslation("テスト", "Test")

        session.clear()

        assertThat(session.chosenService).isNull()
        assertThat(session.getTranslation("テスト")).isNull()
    }

    @Test
    fun `clearTranslations clears cached translations while preserving chosenService`() {
        session.chosenService = TranslationChoice.Standard(TranslationService.GOOGLE)
        session.setTranslation("テスト", "Test")

        session.clearTranslations()

        assertThat(session.chosenService).isEqualTo(TranslationChoice.Standard(TranslationService.GOOGLE))
        assertThat(session.getTranslation("テスト")).isNull()
    }
}
