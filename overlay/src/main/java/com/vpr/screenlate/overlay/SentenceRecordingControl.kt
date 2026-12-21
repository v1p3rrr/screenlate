package com.vpr.screenlate.overlay

import androidx.annotation.MainThread
import com.vpr.screenlate.core.common.Language
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Global control bridge for sentence audio recording runtime actions.
 * Allows the settings UI and overlay controller to share start/stop execution.
 */
object SentenceRecordingControl {
    var startRecordingAction: ((Language) -> Unit)? = null

    var stopRecordingAction: (() -> Unit)? = null

    private val _audioPermissionBlocked = MutableStateFlow(false)
    val audioPermissionBlocked: StateFlow<Boolean> = _audioPermissionBlocked.asStateFlow()

    val isAvailable: Boolean get() = startRecordingAction != null

    fun setAudioPermissionBlocked(blocked: Boolean) {
        _audioPermissionBlocked.value = blocked
    }

    @MainThread
    fun startRecording(language: Language): Boolean {
        val action = startRecordingAction ?: return false
        action(language)
        return true
    }

    @MainThread
    fun stopRecording(): Boolean {
        val action = stopRecordingAction ?: return false
        action()
        return true
    }
}
