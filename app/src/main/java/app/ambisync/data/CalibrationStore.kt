package app.ambisync.data

import android.content.Context
import app.ambisync.core.color.ChannelGains

/** White balance gains per entertainment area and channel, from the calibration screen. */
class CalibrationStore(context: Context) {
    private val prefs = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)

    fun load(areaId: String): Map<Int, ChannelGains> =
        prefs.all.keys.filter { it.startsWith("$areaId:") }.mapNotNull { key ->
            val channel = key.substringAfter(':').toIntOrNull() ?: return@mapNotNull null
            val parts = prefs.getString(key, null)?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return@mapNotNull null
            if (parts.size != 3) null else channel to ChannelGains(parts[0], parts[1], parts[2])
        }.toMap()

    fun save(areaId: String, channel: Int, gains: ChannelGains) {
        prefs.edit().putString("$areaId:$channel", "${gains.r},${gains.g},${gains.b}").apply()
    }

    fun reset(areaId: String) {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$areaId:") }.forEach { e.remove(it) }
        e.apply()
    }
}
