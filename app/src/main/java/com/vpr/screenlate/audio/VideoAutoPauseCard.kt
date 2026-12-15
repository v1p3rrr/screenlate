package com.vpr.screenlate.audio

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vpr.screenlate.R
import com.vpr.screenlate.overlay.media.NotificationAccess
import com.vpr.screenlate.overlay.settings.OverlaySettings
import com.vpr.screenlate.ui.components.Hint
import com.vpr.screenlate.ui.components.SectionCard
import com.vpr.screenlate.ui.components.SwitchRow

/** Shared settings card for video auto-pause on Audio and Popup screens. */
@Composable
fun VideoAutoPauseCard(
    settings: OverlaySettings,
    onAutoPauseChange: (Boolean) -> Unit,
    onAutoResumeChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationAccessGranted by remember(context) { mutableStateOf(NotificationAccess.isGranted(context)) }
    var showPermissionDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(context) {
        NotificationAccess.changes.collect {
            notificationAccessGranted = NotificationAccess.isGranted(context)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAccessGranted = NotificationAccess.isGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openNotificationSettings(): Boolean {
        val opened = NotificationAccess.openSettings(context)
        if (!opened) {
            Toast.makeText(context, R.string.video_pause_permission_unavailable, Toast.LENGTH_SHORT).show()
        }
        return opened
    }

    SectionCard(title = stringResource(R.string.video_auto_pause_card_title)) {
        SwitchRow(
            label = stringResource(R.string.video_auto_pause_toggle),
            checked = settings.videoAutoPause,
            onChange = { enabled ->
                notificationAccessGranted = NotificationAccess.isGranted(context)
                if (enabled && !notificationAccessGranted) {
                    showPermissionDialog = true
                } else {
                    onAutoPauseChange(enabled)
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
        if (settings.videoAutoPause) {
            if (notificationAccessGranted) {
                Hint(stringResource(R.string.video_pause_notification_granted))
            } else {
                Text(
                    stringResource(R.string.video_pause_notification_missing),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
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
            text = {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.video_pause_permission_dialog_body))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionDialog = false
                        if (openNotificationSettings()) {
                            onAutoPauseChange(true)
                        }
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
