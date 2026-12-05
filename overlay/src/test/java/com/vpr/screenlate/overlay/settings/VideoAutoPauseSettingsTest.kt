package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VideoAutoPauseSettingsTest {

    private class MemoryDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        private val state = MutableStateFlow(initial)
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
        assertThat(initial.multiWindowCapture).isFalse()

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

        repository.setMultiWindowCapture(true)
        assertThat(repository.settings.first().multiWindowCapture).isTrue()
    }

    @Test
    fun `restored explicit auto-resume opt-out survives enabling auto-pause`() = runTest {
        val restored = preferencesOf(booleanPreferencesKey("popup_video_auto_resume") to false)
        val repository = OverlaySettingsRepository(MemoryDataStore(restored))

        repository.setVideoAutoPause(true)

        assertThat(repository.settings.first().videoAutoResume).isFalse()
    }
}
