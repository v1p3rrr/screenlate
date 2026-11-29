package com.vpr.screenlate.audio

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vpr.screenlate.R
import com.vpr.screenlate.overlay.media.NotificationAccess
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.overlay.settings.VideoPauseMode
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.Segments
import com.vpr.screenlate.ui.components.SwitchRow

/** Shared settings card for experimental video auto-pause on Audio and Popup screens. */
@Composable
fun VideoAutoPauseCard(
    settings: OverlaySettings,
    onAutoPauseChange: (Boolean) -> Unit,
    onAutoResumeChange: (Boolean) -> Unit,
    onPauseModeChange: (VideoPauseMode) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationAccessGranted by remember(context) { mutableStateOf(NotificationAccess.isGranted(context)) }
    var showPermissionDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAccessGranted = NotificationAccess.isGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openNotificationSettings() {
        if (!NotificationAccess.openSettings(context)) {
            Toast.makeText(context, R.string.video_pause_permission_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    SectionCard(title = stringResource(R.string.video_auto_pause_card_title)) {
        SwitchRow(
            label = stringResource(R.string.video_auto_pause_toggle),
            checked = settings.videoAutoPause,
            onChange = { enabled ->
                onAutoPauseChange(enabled)
                if (enabled && !notificationAccessGranted && settings.videoPauseMode != VideoPauseMode.AUDIO_FOCUS) {
                    showPermissionDialog = true
                }
            },
            hint = stringResource(R.string.video_auto_pause_toggle_hint),
        )
        SwitchRow(
            label = stringResource(R.string.video_auto_resume_toggle),
            checked = settings.videoAutoResume,
            onChange = onAutoResumeChange,
            hint = stringResource(R.string.video_auto_resume_toggle_hint),
            enabled = settings.videoAutoPause,
        )
        Text(
            text = stringResource(R.string.video_pause_mode_label),
            style = MaterialTheme.typography.labelLarge,
        )
        Segments(
            options = VideoPauseMode.entries,
            selected = settings.videoPauseMode,
            label = { mode ->
                stringResource(
                    when (mode) {
                        VideoPauseMode.MEDIA_SESSION -> R.string.video_pause_mode_media_session
                        VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS -> R.string.video_pause_mode_both
                        VideoPauseMode.AUDIO_FOCUS -> R.string.video_pause_mode_audio_focus
                    },
                )
            },
            onSelect = onPauseModeChange,
            enabled = settings.videoAutoPause,
            compact = true,
        )
        Hint(
            stringResource(
                when (settings.videoPauseMode) {
                    VideoPauseMode.MEDIA_SESSION -> R.string.video_pause_mode_media_session_hint
                    VideoPauseMode.MEDIA_SESSION_OR_AUDIO_FOCUS -> R.string.video_pause_mode_both_hint
                    VideoPauseMode.AUDIO_FOCUS -> R.string.video_pause_mode_audio_focus_hint
                },
            ),
        )
        if (settings.videoAutoPause && settings.videoPauseMode != VideoPauseMode.AUDIO_FOCUS) {
            if (notificationAccessGranted) {
                Hint(stringResource(R.string.video_pause_notification_granted))
            } else {
                Hint(stringResource(R.string.video_pause_notification_missing))
                OutlinedButton(
                    onClick = { openNotificationSettings() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(R.string.video_pause_notification_grant),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionDialog = false },
            title = { Text(stringResource(R.string.video_pause_permission_dialog_title)) },
            text = { Text(stringResource(R.string.video_pause_permission_dialog_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionDialog = false
                        openNotificationSettings()
                    },
                ) {
                    Text(stringResource(R.string.video_pause_permission_dialog_open))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionDialog = false }) {
                    Text(stringResource(R.string.video_pause_permission_dialog_cancel))
                }
            },
        )
    }
}
