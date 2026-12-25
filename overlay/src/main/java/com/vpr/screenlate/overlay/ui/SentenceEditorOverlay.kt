package com.vpr.screenlate.overlay.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.vpr.screenlate.overlay.sentence.SentenceEditorState

/**
 * Overlay-facing controller for the popup sentence editor, delegating presentation to translucent
 * [SentenceEditorActivity] via [SentenceEditorCoordinator] while dismissing cleanly on screen-off.
 */
internal class SentenceEditorOverlay(
    private val context: Context,
) {
    val isShowing: Boolean get() = SentenceEditorCoordinator.isShowing

    private var screenOffRegistered = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dismiss()
        }
    }

    fun show(
        state: SentenceEditorState,
        primaryColor: Int,
        dark: Boolean,
        eInk: Boolean,
        onCommit: (SentenceEditorState.CommitResult) -> Unit,
        onDismiss: (backgrounded: Boolean) -> Unit,
    ): Boolean {
        unregisterScreenOff()
        val launched = SentenceEditorCoordinator.launch(
            context = context,
            state = state,
            primaryColor = primaryColor,
            dark = dark,
            eInk = eInk,
            onCommit = onCommit,
            onDismiss = { backgrounded ->
                unregisterScreenOff()
                onDismiss(backgrounded)
            },
        )
        if (launched) registerScreenOff()
        return launched
    }

    fun dismiss(notifyDismiss: Boolean = true): Boolean {
        unregisterScreenOff()
        return SentenceEditorCoordinator.dismiss(notifyDismiss = notifyDismiss)
    }

    private fun registerScreenOff() {
        if (screenOffRegistered) return
        ContextCompat.registerReceiver(
            context,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenOffRegistered = true
    }

    private fun unregisterScreenOff() {
        if (!screenOffRegistered) return
        screenOffRegistered = false
        runCatching { context.unregisterReceiver(screenOff) }
    }
}
