package app.ambisync.playback

import android.service.notification.NotificationListenerService

/**
 * Does nothing by itself. An enabled notification listener is the permission that allows
 * MediaSessionManager.getActiveSessions() for other apps' media sessions.
 * Enabled during setup via ADB (`cmd notification allow_listener`).
 */
class MediaListenerService : NotificationListenerService()
