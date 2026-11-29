package app.ambisync.ui.setup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.net.InetSocketAddress
import java.net.Socket

/** Opening Android TV settings pages from the setup wizard, and quick state checks. */
object SystemSettings {
    fun developerOptionsEnabled(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /** "USB debugging" (adbd) switched on; says nothing about the network port. */
    fun usbDebuggingEnabled(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1

    /** Opens a settings page; falls back to the main settings if the device does not have it. */
    fun open(context: Context, action: String) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } catch (_: SecurityException) {
            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** Cheap check whether network ADB listens on localhost (no ADB handshake, no prompt). Blocking. */
    fun adbPortOpen(): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5555), 500) }
        true
    }.getOrDefault(false)
}
