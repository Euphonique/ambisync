package app.ambisync.data

import android.content.Context
import app.ambisync.core.color.ColorProfile
import app.ambisync.core.color.ColorMode
import app.ambisync.core.color.ColorSettings
import app.ambisync.source.SourceRules

/** Colour settings per [ColorProfile] and the profile assigned to each app. */
class ColorStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("color", Context.MODE_PRIVATE)
    private val homePackages by lazy { SourceRules(context).homePackages }

    init {
        migrateSingleProfile()
    }

    fun load(profile: ColorProfile): ColorSettings {
        val d = profile.defaults()
        val p = profile.name
        val general = loadGeneral()
        return d.copy(
            colorMode = general.colorMode,
            sceneCuts = general.sceneCuts,
            ignoreStaticOverlays = general.ignoreStaticOverlays,
            brightness = prefs.getFloat("$p.brightness", d.brightness),
            saturation = prefs.getFloat("$p.saturation", d.saturation),
            smoothingMs = prefs.getFloat("$p.smoothing_ms", d.smoothingMs),
            minBrightness = prefs.getFloat("$p.min_brightness", d.minBrightness),
            gamma = prefs.getFloat("$p.gamma", d.gamma),
            edgeDepth = prefs.getFloat("$p.edge_depth", d.edgeDepth),
        )
    }

    fun save(profile: ColorProfile, s: ColorSettings) {
        val p = profile.name
        prefs.edit()
            .putFloat("$p.brightness", s.brightness)
            .putFloat("$p.saturation", s.saturation)
            .putFloat("$p.smoothing_ms", s.smoothingMs)
            .putFloat("$p.min_brightness", s.minBrightness)
            .putFloat("$p.gamma", s.gamma)
            .putFloat("$p.edge_depth", s.edgeDepth)
            .apply()
    }

    /** Options that apply to all profiles. */
    data class General(
        val colorMode: ColorMode = ColorMode.Average,
        val sceneCuts: Boolean = true,
        val ignoreStaticOverlays: Boolean = true,
        /** Fewer captures while a video plays, so it does not stutter (slightly slower light). */
        val videoSaver: Boolean = true,
    )

    fun loadGeneral(): General {
        val d = General()
        return General(
            colorMode = runCatching { ColorMode.valueOf(prefs.getString("general.color_mode", d.colorMode.name)!!) }.getOrDefault(d.colorMode),
            sceneCuts = prefs.getBoolean("general.scene_cuts", d.sceneCuts),
            ignoreStaticOverlays = prefs.getBoolean("general.ignore_overlays", d.ignoreStaticOverlays),
            videoSaver = prefs.getBoolean("general.video_saver", d.videoSaver),
        )
    }

    fun saveGeneral(g: General) {
        prefs.edit()
            .putString("general.color_mode", g.colorMode.name)
            .putBoolean("general.scene_cuts", g.sceneCuts)
            .putBoolean("general.ignore_overlays", g.ignoreStaticOverlays)
            .putBoolean("general.video_saver", g.videoSaver)
            .apply()
    }

    fun reset(profile: ColorProfile) {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("${profile.name}.") }.forEach { e.remove(it) }
        e.apply()
    }

    /** Profile for an app when no HDR is playing. Home screens default to [ColorProfile.Calm]. */
    fun appProfile(packageName: String): ColorProfile {
        val stored = prefs.getString("app:$packageName", null)?.let { runCatching { ColorProfile.valueOf(it) }.getOrNull() }
        return stored ?: if (packageName in homePackages) ColorProfile.Calm else ColorProfile.Standard
    }

    fun setAppProfile(packageName: String, profile: ColorProfile) =
        prefs.edit().putString("app:$packageName", profile.name).apply()

    /** Profile of all home screens (launchers) together. */
    var homeProfile: ColorProfile
        get() = homePackages.firstOrNull()?.let { appProfile(it) } ?: ColorProfile.Calm
        set(value) = homePackages.forEach { setAppProfile(it, value) }

    /** Profile for live TV (tuner). */
    var tunerProfile: ColorProfile
        get() = prefs.getString("tuner_profile", null)?.let { runCatching { ColorProfile.valueOf(it) }.getOrNull() } ?: ColorProfile.Standard
        set(value) = prefs.edit().putString("tuner_profile", value.name).apply()

    /** Before profiles existed there was one set of values; keep the user's tuning for Standard and HDR. */
    private fun migrateSingleProfile() {
        if (!prefs.contains("brightness")) return
        val old = ColorSettings(
            brightness = prefs.getFloat("brightness", 1f),
            saturation = prefs.getFloat("saturation", 1.25f),
            smoothingMs = prefs.getFloat("smoothing_ms", 100f),
            minBrightness = prefs.getFloat("min_brightness", 0f),
            gamma = prefs.getFloat("gamma", 1f),
            edgeDepth = prefs.getFloat("edge_depth", 0.15f),
        )
        save(ColorProfile.Hdr, old)
        save(ColorProfile.Standard, old.copy(saturation = ColorProfile.Standard.defaults().saturation))
        prefs.edit()
            .remove("brightness").remove("saturation").remove("smoothing_ms")
            .remove("min_brightness").remove("gamma").remove("edge_depth")
            .apply()
    }
}
