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

    @Test
    fun `first activation auto-enables autoResume unless user explicitly disabled it afterward`() = runTest {
        val repository = OverlaySettingsRepository(MemoryDataStore())

        val initial = repository.settings.first()
        assertThat(initial.videoAutoPause).isFalse()
        assertThat(initial.videoAutoResume).isFalse()
        assertThat(initial.videoPauseMode).isEqualTo(VideoPauseMode.MEDIA_SESSION)

        // First enable turns autoResume on automatically.
        repository.setVideoAutoPause(true)
        assertThat(repository.settings.first().videoAutoPause).isTrue()
        assertThat(repository.settings.first().videoAutoResume).isTrue()

        // Explicit user opt-out of autoResume persists across subsequent toggles.
        repository.setVideoAutoResume(false)
        repository.setVideoAutoPause(false)
        repository.setVideoAutoPause(true)
        assertThat(repository.settings.first().videoAutoPause).isTrue()
        assertThat(repository.settings.first().videoAutoResume).isFalse()

        repository.setVideoPauseMode(VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS)
        assertThat(repository.settings.first().videoPauseMode).isEqualTo(VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS)
    }
}
