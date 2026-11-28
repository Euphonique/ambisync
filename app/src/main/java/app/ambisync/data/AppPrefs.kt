package app.ambisync.data

import android.content.Context

/** Plain, non-secret app settings. Secrets (Hue keys, tokens) will go to encrypted storage. */
class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ambisync", Context.MODE_PRIVATE)

    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(value) = prefs.edit().putBoolean("setup_done", value).apply()

    /** Start the sync automatically after the TV boots or the app was updated. */
    var autoStart: Boolean
        get() = prefs.getBoolean("auto_start", true)
        set(value) = prefs.edit().putBoolean("auto_start", value).apply()

    /** True while the user wants the sync service running (false after "Dienst beenden"). */
    var syncEnabled: Boolean
        get() = prefs.getBoolean("sync_enabled", true)
        set(value) = prefs.edit().putBoolean("sync_enabled", value).apply()

    /** Show a short notice when a playing app only delivers black frames (DRM). */
    var drmNotice: Boolean
        get() = prefs.getBoolean("drm_notice", true)
        set(value) = prefs.edit().putBoolean("drm_notice", value).apply()

    /** Whether an automatic start (boot, update, key service) should happen now. */
    fun shouldAutoStart() = setupDone && autoStart && syncEnabled
}
