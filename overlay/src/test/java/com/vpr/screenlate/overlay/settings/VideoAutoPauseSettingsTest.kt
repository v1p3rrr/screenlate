package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VideoAutoPauseSettingsTest {

    private class MemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private val repository = OverlaySettingsRepository(MemoryDataStore())

    @Test
    fun `video auto-pause defaults to disabled and persists toggles and mode`() = runTest {
        val initial = repository.settings.first()
        assertThat(initial.videoAutoPause).isFalse()
        assertThat(initial.videoAutoResume).isFalse()
        assertThat(initial.videoPauseMode).isEqualTo(VideoPauseMode.MEDIA_SESSION)

        repository.setVideoAutoPause(true)
        repository.setVideoAutoResume(true)
        repository.setVideoPauseMode(VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS)

        val updated = repository.settings.first()
        assertThat(updated.videoAutoPause).isTrue()
        assertThat(updated.videoAutoResume).isTrue()
        assertThat(updated.videoPauseMode).isEqualTo(VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS)

        repository.setVideoPauseMode(VideoPauseMode.AUDIO_FOCUS)
        assertThat(repository.settings.first().videoPauseMode).isEqualTo(VideoPauseMode.AUDIO_FOCUS)
    }
}
