package com.vpr.screenlate.overlay.media

import android.service.notification.NotificationListenerService

/**
 * Notification listener required by Android's [android.media.session.MediaSessionManager.getActiveSessions]
 * API so Screenlate can query and control only the foreground player's active media session.
 * Reads no notifications and stores no notification data.
 */
class ScreenlateNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() = NotificationAccess.onListenerChanged()

    override fun onListenerDisconnected() = NotificationAccess.onListenerChanged()

    override fun onDestroy() {
        NotificationAccess.onListenerChanged()
        super.onDestroy()
    }
}
