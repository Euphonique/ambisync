package app.ambisync.data

import android.content.Context

/**
 * Which picture source the capture uses: built-in (default), automatic (an installed plugin if
 * there is one), or one specific plugin. A plugin is only used when chosen deliberately.
 */
class CaptureSourceStore(context: Context) {
    private val prefs = context.getSharedPreferences("capture", Context.MODE_PRIVATE)

    /** [AUTO], [BUILTIN] or a plugin id (flattened component name). */
    var choice: String
        get() = prefs.getString("source", BUILTIN) ?: BUILTIN
        set(value) = prefs.edit().putString("source", value).apply()

    companion object {
        const val AUTO = "auto"
        const val BUILTIN = "builtin"
    }
}
