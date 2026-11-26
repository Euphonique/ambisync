package app.ambisync.data

import android.content.Context
import app.ambisync.core.color.ColorSettings

/** Persists the user's colour settings. */
class ColorStore(context: Context) {
    private val prefs = context.getSharedPreferences("color", Context.MODE_PRIVATE)

    fun load(): ColorSettings {
        val d = ColorSettings()
        return d.copy(
            brightness = prefs.getFloat("brightness", d.brightness),
            saturation = prefs.getFloat("saturation", d.saturation),
            smoothingMs = prefs.getFloat("smoothing_ms", d.smoothingMs),
            minBrightness = prefs.getFloat("min_brightness", d.minBrightness),
            gamma = prefs.getFloat("gamma", d.gamma),
            edgeDepth = prefs.getFloat("edge_depth", d.edgeDepth),
        )
    }

    fun save(s: ColorSettings) {
        prefs.edit()
            .putFloat("brightness", s.brightness)
            .putFloat("saturation", s.saturation)
            .putFloat("smoothing_ms", s.smoothingMs)
            .putFloat("min_brightness", s.minBrightness)
            .putFloat("gamma", s.gamma)
            .putFloat("edge_depth", s.edgeDepth)
            .apply()
    }

    fun reset() = prefs.edit().clear().apply()
}
