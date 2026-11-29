package com.vpr.screenlate.overlay.media

import android.service.notification.NotificationListenerService

/**
 * Empty notification listener required by Android's [android.media.session.MediaSessionManager.getActiveSessions]
 * API so Screenlate can query and control only the foreground player's active media session.
 * Reads no notifications and stores no notification data.
 */
class ScreenlateNotificationListenerService : NotificationListenerService()
