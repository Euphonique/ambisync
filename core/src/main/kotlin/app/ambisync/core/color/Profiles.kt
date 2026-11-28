package app.ambisync.core.color

/** Dynamic range of the video currently shown, as reported by the compositor. */
enum class HdrMode { Sdr, Hdr10, Hlg }

/** Colour profiles; each has its own [ColorSettings]. */
enum class ColorProfile {
    /** Regular (SDR) video. */
    Standard,

    /** HDR10 / HLG / Dolby Vision: the capture is SDR and looks pale, so colours are boosted. */
    Hdr,

    /** Home screens and menus: dimmer and slower so browsing does not flicker. */
    Calm,

    /** Game consoles: no smoothing, fastest possible reaction. */
    Game,
    ;

    /** Factory defaults of this profile. */
    fun defaults(): ColorSettings = when (this) {
        Standard -> ColorSettings(saturation = 1.1f, smoothingMs = 100f)
        Hdr -> ColorSettings(saturation = 1.4f, smoothingMs = 100f)
        Calm -> ColorSettings(brightness = 0.6f, saturation = 1.0f, smoothingMs = 400f)
        Game -> ColorSettings(saturation = 1.2f, smoothingMs = 0f)
    }

    companion object {
        /**
         * The profile to use:
         * - a game console, or an app assigned [Game], gets [Game] (reaction time matters most),
         * - HDR content gets [Hdr] (it needs the boost regardless of the app),
         * - otherwise the profile assigned to the app (an app assigned [Hdr] always uses it).
         */
        fun select(hdr: HdrMode, assigned: ColorProfile, game: Boolean = false): ColorProfile = when {
            game || assigned == Game -> Game
            hdr != HdrMode.Sdr -> Hdr
            else -> assigned
        }
    }
}

object HdrDetection {
    /**
     * Parses `dumpsys SurfaceFlinger` output. A layer with a BT.2020 PQ (HDR10, Dolby Vision) or
     * HLG dataspace means HDR video is on screen.
     */
    fun parse(dumpsys: String): HdrMode = when {
        Regex("""dataspace=BT2020(_ITU)?_PQ""").containsMatchIn(dumpsys) -> HdrMode.Hdr10
        Regex("""dataspace=BT2020(_ITU)?_HLG""").containsMatchIn(dumpsys) -> HdrMode.Hlg
        else -> HdrMode.Sdr
    }
}
