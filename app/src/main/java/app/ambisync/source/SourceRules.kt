package app.ambisync.source

import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.ambisync.core.orchestrator.Source

/**
 * Which sources should be synchronised. Defaults: everything on, except launchers, settings and
 * AmbiSync itself. Explicit user choices are stored per app and per input type.
 */
class SourceRules(private val context: Context) {
    private val prefs = context.getSharedPreferences("sources", Context.MODE_PRIVATE)

    /** Apps that are off by default: home screens, system settings, AmbiSync. */
    val defaultOff: Set<String> by lazy {
        val pm = context.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val settings = Intent(Settings.ACTION_SETTINGS)
        (pm.queryIntentActivities(home, 0) + pm.queryIntentActivities(settings, 0))
            .map { it.activityInfo.packageName }
            .toSet() + context.packageName
    }

    fun isAppEnabled(packageName: String): Boolean =
        prefs.getBoolean("app:$packageName", packageName !in defaultOff)

    fun setAppEnabled(packageName: String, enabled: Boolean) =
        prefs.edit().putBoolean("app:$packageName", enabled).apply()

    var hdmiEnabled: Boolean
        get() = prefs.getBoolean("hdmi", true)
        set(value) = prefs.edit().putBoolean("hdmi", value).apply()

    var tunerEnabled: Boolean
        get() = prefs.getBoolean("tuner", true)
        set(value) = prefs.edit().putBoolean("tuner", value).apply()

    /** Use a paired Sync Box for HDMI (otherwise AmbiSync captures HDMI itself). */
    var useSyncBox: Boolean
        get() = prefs.getBoolean("use_syncbox", true)
        set(value) = prefs.edit().putBoolean("use_syncbox", value).apply()

    fun isEnabled(source: Source): Boolean = when (source) {
        Source.Standby -> false
        is Source.App -> isAppEnabled(source.packageName)
        is Source.Hdmi -> hdmiEnabled
        is Source.TvTuner -> tunerEnabled
    }
}
