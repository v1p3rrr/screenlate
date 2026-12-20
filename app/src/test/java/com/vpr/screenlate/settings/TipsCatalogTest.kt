package com.vpr.screenlate.settings

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.R
import com.vpr.screenlate.languages.FirstRunIntroCatalog
import org.junit.Test

class TipsCatalogTest {

    @Test
    fun `sections cover bubble, popup, and settings with and without sentence audio`() {
        val withoutAudio = TipsCatalog.sections(includeSentenceAudio = false)
        assertThat(withoutAudio).hasSize(3)
        assertThat(withoutAudio[0].items).hasSize(5)
        assertThat(withoutAudio[1].items).hasSize(10)
        assertThat(withoutAudio[2].items).hasSize(9)
        assertThat(withoutAudio.flatMap { it.items }.map { it.bodyRes }).containsAtLeast(
            R.string.tips_bubble_hold_body,
            R.string.tips_popup_anki_hold_body,
        )
        assertThat(withoutAudio.flatMap { it.items }.map { it.titleRes }).doesNotContain(
            R.string.tips_more_sentence_audio_title,
        )

        val withAudio = TipsCatalog.sections(includeSentenceAudio = true)
        assertThat(withAudio).hasSize(3)
        assertThat(withAudio[0].items).hasSize(5)
        assertThat(withAudio[1].items).hasSize(10)
        assertThat(withAudio[2].items).hasSize(10)
        assertThat(withAudio.flatMap { it.items }.map { it.bodyRes }).containsAtLeast(
            R.string.tips_bubble_hold_body_audio,
            R.string.tips_popup_anki_hold_body_audio,
        )
        assertThat(withAudio.flatMap { it.items }.map { it.titleRes }).contains(
            R.string.tips_more_sentence_audio_title,
        )
    }

    @Test
    fun `every section, item, visual, and target has valid resource ids`() {
        for (section in TipsCatalog.sections(includeSentenceAudio = true)) {
            assertThat(section.titleRes).isNotEqualTo(0)
            assertThat(section.items).isNotEmpty()
            for (item in section.items) {
                assertThat(item.titleRes).isNotEqualTo(0)
                assertThat(item.bodyRes).isNotEqualTo(0)
                if (item.visual is TipVisual.Icon) {
                    assertThat(item.visual.iconRes).isNotEqualTo(0)
                }
                item.target?.let { assertThat(it.labelRes).isNotEqualTo(0) }
            }
        }
    }

    @Test
    fun `settings targets include anki and audio`() {
        val withoutAudio = TipsCatalog.sections(includeSentenceAudio = false)
            .flatMap { it.items }
            .mapNotNull { it.target }
            .toSet()
        assertThat(withoutAudio).containsExactly(
            TipTarget.BUBBLE,
            TipTarget.POPUP,
            TipTarget.TRANSLATION,
            TipTarget.AI,
            TipTarget.RECOGNITION,
            TipTarget.BACKGROUND,
            TipTarget.ANKI,
            TipTarget.AUDIO,
            TipTarget.YOMITAN_IMPORT,
            TipTarget.BACKUP,
        )

        val withAudio = TipsCatalog.sections(includeSentenceAudio = true)
            .flatMap { it.items }
            .mapNotNull { it.target }
            .toSet()
        assertThat(withAudio).containsExactly(
            TipTarget.BUBBLE,
            TipTarget.POPUP,
            TipTarget.TRANSLATION,
            TipTarget.AI,
            TipTarget.RECOGNITION,
            TipTarget.BACKGROUND,
            TipTarget.ANKI,
            TipTarget.AUDIO,
            TipTarget.SENTENCE_AUDIO_GUIDE,
            TipTarget.YOMITAN_IMPORT,
            TipTarget.BACKUP,
        )
    }

    @Test
    fun `backup tips follow auto pause and only the Anki row offers Anki help`() {
        val sections = TipsCatalog.sections()
        val more = sections.last().items
        val pause = more.indexOfFirst { it.titleRes == R.string.tips_more_video_auto_pause_title }
        assertThat(more.drop(pause + 1).take(2).map { it.target })
            .containsExactly(TipTarget.YOMITAN_IMPORT, TipTarget.BACKUP).inOrder()
        assertThat(sections.flatMap { it.items }.filter { it.hasAnkiHelp }.map { it.target })
            .containsExactly(TipTarget.ANKI)
        assertThat(sections.flatMap { it.items }.filter { it.hasEngineLegend }.map { it.target })
            .containsExactly(TipTarget.RECOGNITION)
    }

    @Test
    fun `first run intro catalog covers four distinct overview items`() {
        val items = FirstRunIntroCatalog.items()
        assertThat(items).hasSize(4)
        assertThat(items.map { it.titleRes }.toSet()).hasSize(4)
        assertThat(items.map { it.bodyRes }.toSet()).hasSize(4)
        items.forEach { item ->
            assertThat(item.titleRes).isNotEqualTo(0)
            assertThat(item.bodyRes).isNotEqualTo(0)
        }
        assertThat(items.map { it.illustration }).containsExactlyElementsIn(WelcomeIllustration.entries).inOrder()
    }
}
