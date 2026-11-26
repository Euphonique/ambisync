package app.ambisync.service

import app.ambisync.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.ambisync.R
import app.ambisync.data.AppPrefs
import app.ambisync.sync.SyncController

/**
 * Foreground service hosting the capture pipeline (later also Hue streaming and the orchestrator).
 */
class SyncService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            },
        )
        SyncController.start(this)
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, WATCHDOG_MS)
        return START_STICKY
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            // The controller loop beats every tick; restart it if it got stuck or died.
            if (!SyncController.isHealthy()) {
                android.util.Log.w("AmbiSync", "Watchdog: controller not healthy, restarting")
                SyncController.stop()
                SyncController.start(this@SyncService)
            }
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdog)
        SyncController.stop()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, tr("Lichtsync", "Light sync"), NotificationManager.IMPORTANCE_LOW),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr("AmbiSync läuft", "AmbiSync is running"))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "sync"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "app.ambisync.STOP"
        private const val WATCHDOG_MS = 30_000L

        /** User wants the sync running: start and remember it for autostart. */
        fun start(context: Context) {
            AppPrefs(context).syncEnabled = true
            startInternal(context)
        }

        /** User ends the sync: stop and do not autostart until started again. */
        fun stop(context: Context) {
            AppPrefs(context).syncEnabled = false
            context.stopService(Intent(context, SyncService::class.java))
        }

        /** Automatic start (boot, update, key service) without touching the user's choice. */
        fun startIfEnabled(context: Context): Boolean {
            if (!AppPrefs(context).shouldAutoStart()) return false
            return runCatching { startInternal(context) }
                .onFailure { android.util.Log.w("AmbiSync", "Autostart failed", it) }
                .isSuccess
        }

        private fun startInternal(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SyncService::class.java))
        }
    }
}
