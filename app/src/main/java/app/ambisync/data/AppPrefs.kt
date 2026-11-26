package app.ambisync.data

import android.content.Context

/** Plain, non-secret app settings. Secrets (Hue keys, tokens) will go to encrypted storage. */
class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ambisync", Context.MODE_PRIVATE)

    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done", false)
        set(value) = prefs.edit().putBoolean("setup_done", value).apply()
}
