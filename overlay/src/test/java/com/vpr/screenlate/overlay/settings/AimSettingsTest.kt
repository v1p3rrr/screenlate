package com.vpr.screenlate.overlay.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.vpr.screenlate.overlay.settings.AimMode.ABOVE_FINGER
import com.vpr.screenlate.overlay.settings.AimMode.BELOW_FINGER
import com.vpr.screenlate.overlay.settings.AimMode.BUBBLE_CENTER
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AimSettingsTest {
    private class MemoryDataStore(initial: Preferences) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    @Test
    fun `cycles in enum order and starts at the first mode if current mode is unchecked`() {
        val settings = OverlaySettings(aimCycle = setOf(BELOW_FINGER, ABOVE_FINGER, BUBBLE_CENTER))
        assertThat(settings.nextAimMode()).isEqualTo(BUBBLE_CENTER)
        assertThat(settings.copy(aimMode = BUBBLE_CENTER).nextAimMode()).isEqualTo(BELOW_FINGER)
        assertThat(settings.copy(aimMode = BELOW_FINGER).nextAimMode()).isEqualTo(ABOVE_FINGER)
        assertThat(settings.copy(aimMode = BUBBLE_CENTER, aimCycle = setOf(ABOVE_FINGER, BELOW_FINGER)).nextAimMode())
            .isEqualTo(ABOVE_FINGER)
    }

    @Test
    fun `restored cycle ignores unknown values and falls back when fewer than two are valid`() = runTest {
        val key = stringSetPreferencesKey("overlay_aim_cycle")
        val store = MemoryDataStore(preferencesOf(key to setOf("FUTURE_MODE", BELOW_FINGER.name)))
        val repository = OverlaySettingsRepository(store)
        assertThat(repository.settings.first().aimCycle).containsExactly(ABOVE_FINGER, BUBBLE_CENTER)
        repository.toggleAimCycle(ABOVE_FINGER)
        assertThat(repository.settings.first().aimCycle).containsExactly(ABOVE_FINGER, BUBBLE_CENTER)
        repository.toggleAimCycle(BELOW_FINGER)
        repository.toggleAimCycle(BUBBLE_CENTER)
        repository.setAimMode(BELOW_FINGER)
        val restored = OverlaySettingsRepository(store).settings.first()
        assertThat(restored.aimCycle).containsExactly(ABOVE_FINGER, BELOW_FINGER)
        assertThat(restored.aimMode).isEqualTo(BELOW_FINGER)
    }
}
