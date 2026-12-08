package com.vpr.screenlate.overlay

import androidx.annotation.MainThread
import com.vpr.screenlate.core.common.Language

/**
 * Global control bridge for sentence audio recording runtime actions.
 * Allows the settings UI and overlay controller to share start/stop execution.
 */
object SentenceRecordingControl {
    var startRecordingAction: ((Language) -> Unit)? = null

    var stopRecordingAction: (() -> Unit)? = null

    val isAvailable: Boolean get() = startRecordingAction != null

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
