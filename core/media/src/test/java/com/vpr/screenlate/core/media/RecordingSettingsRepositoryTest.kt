package com.vpr.screenlate.core.media

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RecordingSettingsRepositoryTest {
    @Test
    fun firstGuideIsClaimedOnceAcrossStartsAndRepositoryInstances() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        val claims = List(3) { async { repository.claimFirstRecordingGuide() } }.awaitAll()
        assertThat(claims.count { it }).isEqualTo(1)
        repository.setRecordingEnabled(false)
        assertThat(RecordingSettingsRepository(dataStore).claimFirstRecordingGuide()).isFalse()
    }


    @Test
    fun defaultSettings() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        val settings = repository.settings.first()
        assertThat(settings.recordingEnabled).isFalse()
        assertThat(settings.defaultEditor).isTrue()
        assertThat(settings.normalizeAudio).isTrue()
        assertThat(settings.limits.historyMillis).isEqualTo(300_000L)
        assertThat(settings.limits.waitingMillis).isEqualTo(300_000L)
        assertThat(settings.limits.editorMillis).isEqualTo(120_000L)
        assertThat(settings.minSilenceMillis).isEqualTo(1500L)
        assertThat(settings.silenceMarginMillis).isEqualTo(150L)
        assertThat(settings.fineControlsOpen).isFalse()
        assertThat(settings.nudgeStepMillis).isEqualTo(100L)
    }

    @Test
    fun updateRecordingEnabled() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setRecordingEnabled(true)
        assertThat(repository.settings.first().recordingEnabled).isTrue()

        repository.setRecordingEnabled(false)
        assertThat(repository.settings.first().recordingEnabled).isFalse()
    }

    @Test
    fun updateDefaultEditor() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setDefaultEditor(false)
        assertThat(repository.settings.first().defaultEditor).isFalse()

        repository.setDefaultEditor(true)
        assertThat(repository.settings.first().defaultEditor).isTrue()
    }

    @Test
    fun updateNormalizeAudio() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setNormalizeAudio(false)
        assertThat(repository.settings.first().normalizeAudio).isFalse()

        repository.setNormalizeAudio(true)
        assertThat(repository.settings.first().normalizeAudio).isTrue()
    }

    @Test
    fun updateLimits() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        val newLimits = RecordingLimits(historyMillis = 60_000L, waitingMillis = 120_000L, editorMillis = 180_000L)
        repository.setLimits(newLimits)

        val settings = repository.settings.first()
        assertThat(settings.limits.historyMillis).isEqualTo(60_000L)
        assertThat(settings.limits.waitingMillis).isEqualTo(120_000L)
        assertThat(settings.limits.editorMillis).isEqualTo(180_000L)
    }

    @Test
    fun successiveDurationStepsUseTheLatestStoredValues() = runTest {
        val repository = RecordingSettingsRepository(MemoryDataStore())
        repository.updateLimits { it.copy(historyMillis = it.historyMillis + 30_000) }
        repository.updateLimits { it.copy(waitingMillis = it.waitingMillis + 30_000) }
        repository.updateLimits { it.copy(historyMillis = it.historyMillis + 30_000) }
        assertThat(repository.settings.first().limits).isEqualTo(
            RecordingLimits(historyMillis = 360_000, waitingMillis = 330_000, editorMillis = 120_000),
        )
    }

    @Test
    fun updateSilenceParameters() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setMinSilenceMillis(2000L)
        repository.setSilenceMarginMillis(200L)

        val settings = repository.settings.first()
        assertThat(settings.minSilenceMillis).isEqualTo(2000L)
        assertThat(settings.silenceMarginMillis).isEqualTo(200L)
    }

    @Test
    fun restoredInvalidSettingsUseDefaults() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        dataStore.edit {
            it[RecordingSettingsRepository.HISTORY_MILLIS] = -1L
            it[RecordingSettingsRepository.MIN_SILENCE_MILLIS] = -1L
            it[RecordingSettingsRepository.SILENCE_MARGIN_MILLIS] = Long.MAX_VALUE
        }

        val settings = repository.settings.first()
        assertThat(settings.limits).isEqualTo(RecordingLimits())
        assertThat(settings.minSilenceMillis).isEqualTo(RecordingSettings.DEFAULT_MIN_SILENCE_MILLIS)
        assertThat(settings.silenceMarginMillis).isEqualTo(RecordingSettings.DEFAULT_SILENCE_MARGIN_MILLIS)
    }

    @Test
    fun restoredOverflowSilenceDurationUsesDefault() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        dataStore.edit {
            it[RecordingSettingsRepository.MIN_SILENCE_MILLIS] = Long.MAX_VALUE
            it[RecordingSettingsRepository.SILENCE_MARGIN_MILLIS] = -1L
        }

        val settings = repository.settings.first()
        assertThat(settings.minSilenceMillis).isEqualTo(RecordingSettings.DEFAULT_MIN_SILENCE_MILLIS)
        assertThat(settings.silenceMarginMillis).isEqualTo(RecordingSettings.DEFAULT_SILENCE_MARGIN_MILLIS)
    }

    @Test
    fun silenceParameterBoundariesRemainValid() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setMinSilenceMillis(100L)
        repository.setSilenceMarginMillis(0L)
        repository.settings.first().let {
            assertThat(it.minSilenceMillis).isEqualTo(100L)
            assertThat(it.silenceMarginMillis).isEqualTo(0L)
        }

        repository.setMinSilenceMillis(30_000L)
        repository.setSilenceMarginMillis(2_000L)
        repository.settings.first().let {
            assertThat(it.minSilenceMillis).isEqualTo(30_000L)
            assertThat(it.silenceMarginMillis).isEqualTo(2_000L)
        }
    }

    @Test
    fun corruptedLimitFallsBackIndependentlyWithoutResettingValidLimits() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        dataStore.edit {
            it[RecordingSettingsRepository.HISTORY_MILLIS] = 45_000L
            it[RecordingSettingsRepository.WAITING_MILLIS] = 180_000L
            it[RecordingSettingsRepository.EDITOR_MILLIS] = 240_000L
        }

        val settings = repository.settings.first()
        assertThat(settings.limits.historyMillis).isEqualTo(300_000L)
        assertThat(settings.limits.waitingMillis).isEqualTo(180_000L)
        assertThat(settings.limits.editorMillis).isEqualTo(240_000L)
    }

    @Test
    fun updateFineControlsAndNudgeStep() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)

        repository.setFineControlsOpen(true)
        repository.setNudgeStepMillis(50L)
        repository.settings.first().let {
            assertThat(it.fineControlsOpen).isTrue()
            assertThat(it.nudgeStepMillis).isEqualTo(50L)
        }

        repository.setFineControlsOpen(false)
        repository.setNudgeStepMillis(1000L)
        repository.settings.first().let {
            assertThat(it.fineControlsOpen).isFalse()
            assertThat(it.nudgeStepMillis).isEqualTo(1000L)
        }
    }

    @Test
    fun restoredInvalidNudgeStepUsesDefault() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        dataStore.edit {
            it[RecordingSettingsRepository.NUDGE_STEP_MILLIS] = 75L
            it[RecordingSettingsRepository.FINE_CONTROLS_OPEN] = true
        }

        val settings = repository.settings.first()
        assertThat(settings.fineControlsOpen).isTrue()
        assertThat(settings.nudgeStepMillis).isEqualTo(RecordingSettings.DEFAULT_NUDGE_STEP_MILLIS)
    }

    @Test
    fun restoredWrongTypePreferencesFallBackToDefaultsInsteadOfThrowing() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        dataStore.edit {
            it[stringPreferencesKey(RecordingSettingsRepository.FINE_CONTROLS_OPEN.name)] = "true"
            it[stringPreferencesKey(RecordingSettingsRepository.NUDGE_STEP_MILLIS.name)] = "200"
            it[stringPreferencesKey(RecordingSettingsRepository.HISTORY_MILLIS.name)] = "bad"
        }

        val settings = repository.settings.first()
        assertThat(settings.fineControlsOpen).isFalse()
        assertThat(settings.nudgeStepMillis).isEqualTo(RecordingSettings.DEFAULT_NUDGE_STEP_MILLIS)
        assertThat(settings.limits).isEqualTo(RecordingLimits())
    }

    @Test
    fun unrelatedPreferenceWritesDoNotReEmitRecordingSettings() = runTest {
        val dataStore = MemoryDataStore()
        val repository = RecordingSettingsRepository(dataStore)
        val emissions = mutableListOf<RecordingSettings>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.settings.collect { emissions += it }
        }

        dataStore.edit { it[intPreferencesKey("unrelated_setting")] = 42 }
        dataStore.edit { it[intPreferencesKey("unrelated_setting")] = 43 }
        assertThat(emissions).hasSize(1)

        repository.setNormalizeAudio(false)
        assertThat(emissions).hasSize(2)
        assertThat(emissions.last().normalizeAudio).isFalse()
        job.cancel()
    }
}
