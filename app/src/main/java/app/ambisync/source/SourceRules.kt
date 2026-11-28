package app.ambisync.source

import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.ambisync.core.orchestrator.Source

/**
 * Which sources should be synchronised. Defaults: everything on (including the home screen),
 * except system settings and AmbiSync itself. Explicit user choices are stored per app and per
 * input type; all launchers share one "home screen" switch.
 */
class SourceRules(private val context: Context) {
    private val prefs = context.getSharedPreferences("sources", Context.MODE_PRIVATE)

    /** Launchers (Google TV home, Projectivy, ...). Controlled by [homeEnabled]. */
    val homePackages: Set<String> by lazy {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet() -
            context.packageName
    }

    /** Apps that are off by default: system settings and AmbiSync. */
    val defaultOff: Set<String> by lazy {
        val settings = Intent(Settings.ACTION_SETTINGS)
        context.packageManager.queryIntentActivities(settings, 0).map { it.activityInfo.packageName }.toSet() +
            context.packageName
    }

    fun isAppEnabled(packageName: String): Boolean =
        if (packageName in homePackages) homeEnabled
        else prefs.getBoolean("app:$packageName", packageName !in defaultOff)

    var homeEnabled: Boolean
        get() = prefs.getBoolean("home", true)
        set(value) = prefs.edit().putBoolean("home", value).apply()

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

    val games by lazy { GameInputs(context) }

    /**
     * Setting of an HDMI port: [HDMI_OFF], [HDMI_AUTO] or a colour profile name.
     * Migrated from the former global HDMI switch and the per-input game mode.
     */
    fun hdmiSetting(portId: String): String = prefs.getString("hdmi:$portId", null) ?: when {
        !hdmiEnabled -> HDMI_OFF
        // Former global switch "Sync Box für HDMI nutzen": every enabled port went through the box.
        useSyncBox && syncBoxPaired() -> HDMI_SYNC_BOX
        games.mode(portId) == GameInputs.Mode.On -> app.ambisync.core.color.ColorProfile.Game.name
        games.mode(portId) == GameInputs.Mode.Off -> app.ambisync.core.color.ColorProfile.Standard.name
        else -> HDMI_AUTO
    }

    fun setHdmiSetting(portId: String, value: String) = prefs.edit().putString("hdmi:$portId", value).apply()

    /** The port is set to hand the lights to the Sync Box. */
    fun hdmiUsesSyncBox(inputId: String): Boolean = hdmiSetting(games.portOf(inputId)) == HDMI_SYNC_BOX

    private fun syncBoxPaired() = app.ambisync.syncbox.SyncBoxStore(context).isPaired()

    /** Profile wanted for an HDMI source; null = automatic (console -> Game, otherwise Standard). */
    fun hdmiProfile(inputId: String): app.ambisync.core.color.ColorProfile? =
        hdmiSetting(games.portOf(inputId)).let { v -> runCatching { app.ambisync.core.color.ColorProfile.valueOf(v) }.getOrNull() }

    fun isEnabled(source: Source): Boolean = when (source) {
        Source.Standby -> false
        is Source.App -> isAppEnabled(source.packageName)
        is Source.Hdmi -> hdmiSetting(games.portOf(source.inputId)) != HDMI_OFF
        is Source.TvTuner -> tunerEnabled
    }

    companion object {
        const val HDMI_OFF = "off"
        const val HDMI_AUTO = "auto"
        const val HDMI_SYNC_BOX = "syncbox"
    }
}
