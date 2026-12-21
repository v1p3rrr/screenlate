package com.vpr.screenlate.overlay

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.vpr.screenlate.core.media.PcmCoordinatorFailure
import com.vpr.screenlate.core.media.SentenceRecordingState

/** Maps each mid-recording failure reason to a distinct user-facing message. */
@StringRes
internal fun PcmCoordinatorFailure.messageRes(): Int = when (this) {
    PcmCoordinatorFailure.SOURCE_START_FAILED -> R.string.overlay_recording_failed_source_start
    PcmCoordinatorFailure.SOURCE_READ_FAILED -> R.string.overlay_recording_failed_source_read
    PcmCoordinatorFailure.SOURCE_STOP_FAILED -> R.string.overlay_recording_failed_source_stop
    PcmCoordinatorFailure.QUEUE_OVERFLOW -> R.string.overlay_recording_failed_queue_overflow
    PcmCoordinatorFailure.QUEUE_DISCONTINUITY -> R.string.overlay_recording_failed_queue_discontinuity
    PcmCoordinatorFailure.STORAGE_QUOTA_EXCEEDED -> R.string.overlay_recording_failed_storage_quota
    PcmCoordinatorFailure.STORAGE_IO_ERROR -> R.string.overlay_recording_failed_storage_io
    PcmCoordinatorFailure.PLAYBACK_STOP_FAILED -> R.string.overlay_recording_failed_playback_stop
}

/** Emits at most one failure message per distinct [SentenceRecordingState.Failed] transition. */
internal class RecordingFailureTracker {
    private var lastNotified: SentenceRecordingState.Failed? = null

    @StringRes
    fun messageFor(state: SentenceRecordingState): Int? {
        if (state !is SentenceRecordingState.Failed) {
            lastNotified = null
            return null
        }
        if (lastNotified === state) return null
        lastNotified = state
        return state.failure.messageRes()
    }
}

/** Posts a status notification that opens App Settings when RECORD_AUDIO is permanently denied. */
internal object AudioPermissionNotification {
    private const val CHANNEL_ID = "service_off"
    private const val NOTIFICATION_ID = 4

    @SuppressLint("MissingPermission")
    fun show(context: Context): Boolean {
        if (!ServiceOffNotification.allowed(context)) return false
        val manager = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.overlay_service_off_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val settingsIntent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(context, NOTIFICATION_ID, settingsIntent, PendingIntent.FLAG_IMMUTABLE)
        val text = context.getString(R.string.overlay_recording_audio_permission_blocked)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_bubble)
            .setContentTitle(context.getString(R.string.overlay_recording_notification_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        return try {
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
