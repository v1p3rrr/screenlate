package com.vpr.screenlate.overlay.media

import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Checks and opens system notification-listener access needed for [ScreenlateNotificationListenerService]. */
object NotificationAccess {
    private val listenerChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A listener connection changed. Recheck [isGranted] for the current system approval. */
    val changes = listenerChanges.asSharedFlow()

    internal fun onListenerChanged() {
        listenerChanges.tryEmit(Unit)
    }

    /** Returns the component name of [ScreenlateNotificationListenerService] for platform listener queries. */
    fun componentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, ScreenlateNotificationListenerService::class.java)

    /** Returns whether system notification-listener access is currently enabled for Screenlate. */
    fun isGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null) return nm.isNotificationListenerAccessGranted(componentName(context))
        }
        return NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    /** Opens system notification-listener settings; returns false when no settings screen handles the intent. */
    fun openSettings(context: Context): Boolean {
        val component = componentName(context).flattenToString()
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }.apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            openFallbackSettings(context)
        } catch (_: SecurityException) {
            openFallbackSettings(context)
        }
    }

    private fun openFallbackSettings(context: Context): Boolean {
        val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(fallback)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
