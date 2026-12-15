package com.vpr.screenlate.core.media

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.vpr.screenlate.core.common.settings.cached
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class RecordingSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private fun Preferences.booleanOrNull(key: Preferences.Key<Boolean>): Boolean? = asMap()[key] as? Boolean
    private fun Preferences.longOrNull(key: Preferences.Key<Long>): Long? = asMap()[key] as? Long

    private val readSettings: (Preferences) -> RecordingSettings = { prefs ->
        val enabled = prefs.booleanOrNull(RECORDING_ENABLED) ?: false
        val defaultEditor = prefs.booleanOrNull(DEFAULT_EDITOR) ?: true
        val normalizeAudio = prefs.booleanOrNull(NORMALIZE_AUDIO) ?: true
        val h = prefs.longOrNull(HISTORY_MILLIS)?.takeIf(::isValidLimit) ?: DEFAULT_HISTORY_MILLIS
        val w = prefs.longOrNull(WAITING_MILLIS)?.takeIf(::isValidLimit) ?: DEFAULT_WAITING_MILLIS
        val e = prefs.longOrNull(EDITOR_MILLIS)?.takeIf(::isValidLimit) ?: DEFAULT_EDITOR_MILLIS
        val validatedLimits = RecordingLimits(historyMillis = h, waitingMillis = w, editorMillis = e)
        val minSilence = prefs.longOrNull(MIN_SILENCE_MILLIS)
            ?.takeIf { it in RecordingSettings.MIN_SILENCE_RANGE }
            ?: RecordingSettings.DEFAULT_MIN_SILENCE_MILLIS
        val silenceMargin = prefs.longOrNull(SILENCE_MARGIN_MILLIS)
            ?.takeIf { it in RecordingSettings.SILENCE_MARGIN_RANGE }
            ?: RecordingSettings.DEFAULT_SILENCE_MARGIN_MILLIS
        val fineControlsOpen = prefs.booleanOrNull(FINE_CONTROLS_OPEN) ?: false
        val nudgeStepMillis = prefs.longOrNull(NUDGE_STEP_MILLIS)
            ?.takeIf { it in RecordingSettings.NUDGE_STEP_OPTIONS }
            ?: RecordingSettings.DEFAULT_NUDGE_STEP_MILLIS
        RecordingSettings(
            recordingEnabled = enabled,
            defaultEditor = defaultEditor,
            normalizeAudio = normalizeAudio,
            limits = validatedLimits,
            minSilenceMillis = minSilence,
            silenceMarginMillis = silenceMargin,
            fineControlsOpen = fineControlsOpen,
            nudgeStepMillis = nudgeStepMillis,
        )
    }

    val settings: Flow<RecordingSettings> = dataStore.data.map { readSettings(it) }

    val cachedSettings: RecordingSettings get() = cachedSettingsOrNull ?: RecordingSettings()

    val cachedSettingsOrNull: RecordingSettings? get() = dataStore.cached(readSettings)

    suspend fun setRecordingEnabled(enabled: Boolean) {
        dataStore.edit { it[RECORDING_ENABLED] = enabled }
    }

    suspend fun claimFirstRecordingGuide(): Boolean {
        var first = false
        dataStore.edit {
            if (it[FIRST_RECORDING_GUIDE] != true) {
                it[FIRST_RECORDING_GUIDE] = true
                first = true
            }
        }
        return first
    }

    suspend fun releaseFirstRecordingGuide() {
        dataStore.edit { it[FIRST_RECORDING_GUIDE] = false }
    }

    suspend fun setDefaultEditor(defaultEditor: Boolean) {
        dataStore.edit { it[DEFAULT_EDITOR] = defaultEditor }
    }

    suspend fun setNormalizeAudio(normalize: Boolean) {
        dataStore.edit { it[NORMALIZE_AUDIO] = normalize }
    }

    suspend fun setLimits(limits: RecordingLimits) {
        updateLimits { limits }
    }

    suspend fun updateLimits(transform: (RecordingLimits) -> RecordingLimits) {
        dataStore.edit { prefs ->
            val limits = transform(readSettings(prefs).limits)
            prefs[HISTORY_MILLIS] = limits.historyMillis
            prefs[WAITING_MILLIS] = limits.waitingMillis
            prefs[EDITOR_MILLIS] = limits.editorMillis
        }
    }

    suspend fun setMinSilenceMillis(millis: Long) {
        require(millis in RecordingSettings.MIN_SILENCE_RANGE)
        dataStore.edit { it[MIN_SILENCE_MILLIS] = millis }
    }

    suspend fun setSilenceMarginMillis(millis: Long) {
        require(millis in RecordingSettings.SILENCE_MARGIN_RANGE)
        dataStore.edit { it[SILENCE_MARGIN_MILLIS] = millis }
    }

    suspend fun setFineControlsOpen(open: Boolean) {
        dataStore.edit { it[FINE_CONTROLS_OPEN] = open }
    }

    suspend fun setNudgeStepMillis(millis: Long) {
        require(millis in RecordingSettings.NUDGE_STEP_OPTIONS)
        dataStore.edit { it[NUDGE_STEP_MILLIS] = millis }
    }

    companion object {
        const val RECORDING_ENABLED_KEY = "sentence_recording_enabled"
        private const val DEFAULT_HISTORY_MILLIS = 300_000L
        private const val DEFAULT_WAITING_MILLIS = 300_000L
        private const val DEFAULT_EDITOR_MILLIS = 120_000L
        private fun isValidLimit(value: Long): Boolean = value in 30_000L..600_000L && value % 30_000L == 0L

        val RECORDING_ENABLED = booleanPreferencesKey(RECORDING_ENABLED_KEY)
        private val FIRST_RECORDING_GUIDE = booleanPreferencesKey("onboarding_sentence_audio_seen")
        val DEFAULT_EDITOR = booleanPreferencesKey("sentence_audio_default_editor")
        val NORMALIZE_AUDIO = booleanPreferencesKey("sentence_audio_normalize")
        val HISTORY_MILLIS = longPreferencesKey("sentence_audio_history_millis")
        val WAITING_MILLIS = longPreferencesKey("sentence_audio_waiting_millis")
        val EDITOR_MILLIS = longPreferencesKey("sentence_audio_editor_millis")
        val MIN_SILENCE_MILLIS = longPreferencesKey("sentence_audio_min_silence_millis")
        val SILENCE_MARGIN_MILLIS = longPreferencesKey("sentence_audio_silence_margin_millis")
        val FINE_CONTROLS_OPEN = booleanPreferencesKey("sentence_audio_fine_controls_open")
        val NUDGE_STEP_MILLIS = longPreferencesKey("sentence_audio_nudge_step_millis")
    }
}
