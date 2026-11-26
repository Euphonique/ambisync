package app.ambisync.core.color

/**
 * Position of a Hue entertainment channel. Hue coordinates: x -1 (left) .. 1 (right),
 * y -1 (front) .. 1 (back), z -1 (floor) .. 1 (ceiling).
 */
data class ChannelPosition(val id: Int, val x: Double, val y: Double, val z: Double)

/** Gamma-encoded sRGB, each component 0..1. */
data class Rgb(val r: Float, val g: Float, val b: Float) {
    companion object {
        val BLACK = Rgb(0f, 0f, 0f)
    }
}

data class ChannelColor(val channelId: Int, val color: Rgb)

/** Rectangle in frame pixels, [left, right) x [top, bottom). */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val isEmpty get() = width <= 0 || height <= 0
}

/** Letterbox / pillarbox bars in pixels. */
data class Insets(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    companion object {
        val NONE = Insets(0, 0, 0, 0)
    }
}

data class ColorSettings(
    /** How far a lamp's sampling region reaches into the picture from the edge (fraction). */
    val edgeDepth: Float = 0.15f,
    /** Extent of a region along the edge (fraction of the edge length). */
    val regionSpan: Float = 0.3f,
    /** 1 = unchanged. Compensates the pale look of HDR content captured as SDR. */
    val saturation: Float = 1.25f,
    /** Output gamma on top of sRGB (>1 darkens mid tones, makes lights calmer). */
    val gamma: Float = 1.0f,
    /** Overall brightness factor 0..1. */
    val brightness: Float = 1.0f,
    /** Floor so lamps never go fully dark (0 = off allowed). */
    val minBrightness: Float = 0.0f,
    /** Smoothing time constant in milliseconds (0 = none). */
    val smoothingMs: Float = 100f,
    /** Pixels with all components at or below this (0..255) count as black for letterbox detection. */
    val blackLevel: Int = 24,
    /** How a region's colour is derived. */
    val colorMode: ColorMode = ColorMode.Average,
    /** On hard scene cuts the lamps jump to the new colours instead of fading. */
    val sceneCuts: Boolean = true,
    /** Ignore bright elements that stay put while the picture moves (channel logos, clocks). */
    val ignoreStaticOverlays: Boolean = true,
)

enum class ColorMode {
    /** Mean colour of the region (in linear light). Natural, can look greyish on very colourful edges. */
    Average,

    /** The most prominent saturated hue of the region. More vivid ambient light. */
    Vivid,
}

/** Per-channel white balance gains from the calibration (1 = unchanged). */
data class ChannelGains(val r: Float = 1f, val g: Float = 1f, val b: Float = 1f) {
    fun apply(c: Rgb) = Rgb((c.r * r).coerceIn(0f, 1f), (c.g * g).coerceIn(0f, 1f), (c.b * b).coerceIn(0f, 1f))

    companion object {
        val NEUTRAL = ChannelGains()
    }
}
