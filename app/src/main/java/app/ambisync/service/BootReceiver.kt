package app.ambisync.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Starts the sync after the TV booted or AmbiSync was updated (both are allowed to start a
 * foreground service from the background). Respects "Automatisch starten" and a manual stop.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            -> Log.i("AmbiSync", "Autostart (${intent.action}): ${SyncService.startIfEnabled(context)}")
        }
    }
}
