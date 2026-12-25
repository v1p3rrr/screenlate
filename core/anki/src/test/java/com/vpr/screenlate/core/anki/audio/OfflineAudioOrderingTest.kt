package com.vpr.screenlate.core.anki.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OfflineAudioOrderingTest {

    @Test
    fun `orderedSubSources follows saved order and appends unseen sources by default priority`() {
        val installed = listOf("jpod_alternate", "forvo", "nhk16", "custom_b", "shinmeikai8", "custom_a", "jpod")
        assertThat(OfflineAudioOrdering.orderedSubSources(installed, emptyList()))
            .containsExactly("nhk16", "shinmeikai8", "forvo", "jpod", "jpod_alternate", "custom_a", "custom_b")
            .inOrder()

        val saved = listOf("forvo", "shinmeikai8", "removed_source")
        assertThat(OfflineAudioOrdering.orderedSubSources(installed, saved))
            .containsExactly("forvo", "shinmeikai8", "nhk16", "jpod", "jpod_alternate", "custom_a", "custom_b")
            .inOrder()
    }

    @Test
    fun `moveSubSource reorders active items and preserves inactive saved items`() {
        val installed = listOf("nhk16", "shinmeikai8", "forvo")
        val moved = OfflineAudioOrdering.moveSubSource(installed, listOf("inactive_src"), index = 2, delta = -1)
        assertThat(moved).containsExactly("nhk16", "forvo", "shinmeikai8", "inactive_src").inOrder()
        assertThat(OfflineAudioOrdering.isDefaultSubSourceOrder(installed, moved)).isFalse()

        val back = OfflineAudioOrdering.moveSubSource(installed, moved, index = 1, delta = 1)
        assertThat(OfflineAudioOrdering.isDefaultSubSourceOrder(installed, back)).isTrue()
    }

    @Test
    fun `subSourcePriority puts saved entries ahead of unseen entries`() {
        val saved = listOf("forvo", "jpod")
        assertThat(OfflineAudioOrdering.subSourcePriority("forvo", saved))
            .isLessThan(OfflineAudioOrdering.subSourcePriority("jpod", saved))
        assertThat(OfflineAudioOrdering.subSourcePriority("jpod", saved))
            .isLessThan(OfflineAudioOrdering.subSourcePriority("nhk16", saved))
        assertThat(OfflineAudioOrdering.subSourcePriority("nhk16", saved))
            .isLessThan(OfflineAudioOrdering.subSourcePriority("shinmeikai8", saved))
    }

    @Test
    fun `cleanCollectionName strips archive and database extensions while keeping copy suffixes`() {
        assertThat(OfflineAudioOrdering.cleanCollectionName("local_audio_2023-06-11.tar.xz"))
            .isEqualTo("local_audio_2023-06-11")
        assertThat(OfflineAudioOrdering.cleanCollectionName("LOCAL.TAR.GZ")).isEqualTo("LOCAL")
        assertThat(OfflineAudioOrdering.cleanCollectionName("forvo_ja.zip")).isEqualTo("forvo_ja")
        assertThat(OfflineAudioOrdering.cleanCollectionName("android.db")).isEqualTo("android")
        assertThat(OfflineAudioOrdering.cleanCollectionName("android.db (2)")).isEqualTo("android (2)")
        assertThat(OfflineAudioOrdering.cleanCollectionName("Shtooka (Russian)")).isEqualTo("Shtooka (Russian)")
        assertThat(OfflineAudioOrdering.cleanCollectionName(".db")).isEqualTo(".db")
    }

    @Test
    fun `offlinePopupSourceLabel uses Variant 1 default for single pack and clean name for multiple packs`() {
        assertThat(OfflineAudioOrdering.offlinePopupSourceLabel("local_audio.tar.xz", 1, "Offline audio"))
            .isEqualTo("Offline audio")
        assertThat(OfflineAudioOrdering.offlinePopupSourceLabel("local_audio.tar.xz", 0, "Offline audio"))
            .isEqualTo("Offline audio")
        assertThat(OfflineAudioOrdering.offlinePopupSourceLabel("local_audio.tar.xz", 2, "Offline audio"))
            .isEqualTo("Offline audio · local_audio")
        assertThat(OfflineAudioOrdering.offlinePopupSourceLabel("android.db (2)", 2, "Офлайн-аудио"))
            .isEqualTo("Офлайн-аудио · android (2)")
        assertThat(OfflineAudioOrdering.offlinePopupSourceLabel("Offline audio", 2, "Offline audio"))
            .isEqualTo("Offline audio")
    }

    @Test
    fun `disambiguateCollectionName appends incrementing suffix case-insensitively`() {
        assertThat(OfflineAudioOrdering.disambiguateCollectionName("android.db", listOf("other.db")))
            .isEqualTo("android.db")
        assertThat(OfflineAudioOrdering.disambiguateCollectionName("android.db", listOf("ANDROID.DB")))
            .isEqualTo("android.db (2)")
        assertThat(
            OfflineAudioOrdering.disambiguateCollectionName(
                "android.db",
                listOf("android.db", "android.db (2)"),
            ),
        ).isEqualTo("android.db (3)")
    }
}
