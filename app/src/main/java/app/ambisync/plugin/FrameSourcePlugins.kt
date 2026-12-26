package app.ambisync.plugin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Capture plugins ("frame sources"): separate apps that deliver the picture to AmbiSync instead of
 * the built-in screenshot capture, e.g. for a TV model with its own capture hardware.
 * The contract is documented in docs/plugins.md; keep both in sync.
 */
object FrameSourcePlugins {
    /** Intent action of a plugin's service. */
    const val ACTION = "app.ambisync.plugin.FRAME_SOURCE"

    /** Permission protecting a plugin's service: only AmbiSync (which holds it) may bind. */
    const val PERMISSION = "app.ambisync.permission.BIND_FRAME_SOURCE"

    /** Plugin API version this AmbiSync understands. */
    const val API_VERSION = 1

    /**
     * Binder call on the plugin's service: AmbiSync passes one end of a socket pair
     * (a ParcelFileDescriptor) over which the plugin then speaks the frame protocol.
     * Apps may not connect to each other's unix sockets (SELinux), but may pass descriptors.
     */
    const val INTERFACE_DESCRIPTOR = "app.ambisync.plugin.IFrameSource"
    const val TRANSACTION_OPEN_STREAM = android.os.IBinder.FIRST_CALL_TRANSACTION

    const val META_API = "app.ambisync.plugin.api"
    const val META_LABEL = "app.ambisync.plugin.label"
    const val META_PRIORITY = "app.ambisync.plugin.priority"

    data class Plugin(
        val component: ComponentName,
        val label: String,
        /** Higher wins in automatic mode. */
        val priority: Int,
        val uid: Int,
    ) {
        /** Stable id for the settings. */
        val id: String get() = component.flattenToString()
    }

    /** Installed plugins with a valid declaration, best first. Problems are reported in [problems]. */
    fun find(context: Context): List<Plugin> = scan(context).first

    /** Declarations AmbiSync ignored, with the reason (shown in the settings, helps plugin authors). */
    fun problems(context: Context): List<String> = scan(context).second

    private fun scan(context: Context): Pair<List<Plugin>, List<String>> {
        val pm = context.packageManager
        val intent = Intent(ACTION)
        val services = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
        val plugins = ArrayList<Plugin>()
        val problems = ArrayList<String>()
        for (info in services) {
            val s = info.serviceInfo ?: continue
            val name = "${s.packageName}/${s.name}"
            val meta = s.metaData
            val api = meta?.getInt(META_API, 0) ?: 0
            when {
                s.permission != PERMISSION -> problems += "$name: service must be protected by $PERMISSION"
                !s.exported -> problems += "$name: service must be exported"
                api != API_VERSION -> problems += "$name: plugin API $api, AmbiSync supports $API_VERSION"
                else -> {
                    val labelRes = meta!!.getInt(META_LABEL, 0)
                    val label = runCatching {
                        if (labelRes != 0) pm.getResourcesForApplication(s.applicationInfo).getString(labelRes) else null
                    }.getOrNull() ?: meta.getString(META_LABEL) ?: s.loadLabel(pm).toString()
                    plugins += Plugin(
                        component = ComponentName(s.packageName, s.name),
                        label = label,
                        priority = meta.getInt(META_PRIORITY, 0),
                        uid = s.applicationInfo.uid,
                    )
                }
            }
        }
        return plugins.sortedByDescending { it.priority } to problems
    }
}
