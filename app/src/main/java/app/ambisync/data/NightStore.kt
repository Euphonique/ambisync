package app.ambisync.data

import android.content.Context
import java.util.Calendar

/** Night mode: dims all profiles in a time window (e.g. 22:00–06:00). */
class NightStore(context: Context) {
    private val prefs = context.getSharedPreferences("night", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    /** Minutes after midnight. */
    var startMinutes: Int
        get() = prefs.getInt("start", 22 * 60)
        set(value) = prefs.edit().putInt("start", value).apply()

    var endMinutes: Int
        get() = prefs.getInt("end", 6 * 60)
        set(value) = prefs.edit().putInt("end", value).apply()

    /** Brightness factor while night mode is active. */
    var dim: Float
        get() = prefs.getFloat("dim", 0.5f)
        set(value) = prefs.edit().putFloat("dim", value).apply()

    fun isActiveNow(): Boolean {
        if (!enabled) return false
        val c = Calendar.getInstance()
        return isInWindow(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), startMinutes, endMinutes)
    }

    companion object {
        /** Handles windows across midnight (start > end). */
        fun isInWindow(now: Int, start: Int, end: Int): Boolean =
            if (start == end) false else if (start < end) now in start until end else now >= start || now < end
    }
}
