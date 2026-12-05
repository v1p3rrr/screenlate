package com.vpr.screenlate.settings

import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.languages.FirstRunIntroCatalog
import org.junit.Test

class TipsCatalogTest {

    @Test
    fun `sections cover bubble, popup, and settings`() {
        val sections = TipsCatalog.sections()
        assertThat(sections).hasSize(3)
        assertThat(sections[0].items).hasSize(5)
        assertThat(sections[1].items).hasSize(8)
        assertThat(sections[2].items).hasSize(6)
    }

    @Test
    fun `every section, item, visual, and target has valid resource ids`() {
        for (section in TipsCatalog.sections()) {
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
    fun `settings targets cover bubble, popup, translation, recognition, background, and anki`() {
        val targets = TipsCatalog.sections()
            .flatMap { it.items }
            .mapNotNull { it.target }
            .toSet()
        assertThat(targets).containsExactly(
            TipTarget.BUBBLE,
            TipTarget.POPUP,
            TipTarget.TRANSLATION,
            TipTarget.RECOGNITION,
            TipTarget.BACKGROUND,
            TipTarget.ANKI,
        )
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
