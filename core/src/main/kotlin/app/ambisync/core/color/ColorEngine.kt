package app.ambisync.core.color

import app.ambisync.core.capture.Frame

/**
 * Turns captured frames into one target colour per Hue channel:
 * letterbox removal → region per channel → linear-light average → saturation / brightness.
 * Smoothing over time happens separately in [ColorSmoother], driven by the send loop,
 * because frames only arrive when the picture changes.
 */
class ColorEngine(
    channels: List<ChannelPosition>,
    settings: ColorSettings = ColorSettings(),
) {
    @Volatile var settings: ColorSettings = settings
    private val channels = channels.toList()
    private val letterbox = LetterboxDetector(settings.blackLevel)

    private var cachedKey: Any? = null
    private var cachedRegions: Map<Int, PixelRect> = emptyMap()

    val insets: Insets get() = letterbox.current

    fun process(frame: Frame): List<ChannelColor> {
        val s = settings
        val insets = letterbox.update(frame)
        val area = PixelRect(insets.left, insets.top, frame.width - insets.right, frame.height - insets.bottom)
        val key = Triple(area, frame.width to frame.height, s.edgeDepth to s.regionSpan)
        if (key != cachedKey) {
            cachedRegions = ZoneMapper.regions(channels, area, s)
            cachedKey = key
        }
        return channels.map { ch ->
            val rect = cachedRegions.getValue(ch.id)
            ChannelColor(ch.id, adjust(averageLinear(frame, rect), s))
        }
    }

    /** Mean colour of [rect] in linear light, components 0..1. */
    internal fun averageLinear(frame: Frame, rect: PixelRect): FloatArray {
        if (rect.isEmpty) return floatArrayOf(0f, 0f, 0f)
        val lut = Srgb.toLinear
        val p = frame.pixels
        var r = 0f
        var g = 0f
        var b = 0f
        for (y in rect.top until rect.bottom) {
            var i = (y * frame.width + rect.left) * 4
            for (x in rect.left until rect.right) {
                r += lut[p[i].toInt() and 0xFF]
                g += lut[p[i + 1].toInt() and 0xFF]
                b += lut[p[i + 2].toInt() and 0xFF]
                i += 4
            }
        }
        val n = (rect.width * rect.height).toFloat()
        return floatArrayOf(r / n, g / n, b / n)
    }

    companion object {
        /** Saturation, brightness and gamma in linear light; returns gamma-encoded sRGB. */
        fun adjust(linear: FloatArray, s: ColorSettings): Rgb {
            var r = linear[0]
            var g = linear[1]
            var b = linear[2]
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            r = lum + (r - lum) * s.saturation
            g = lum + (g - lum) * s.saturation
            b = lum + (b - lum) * s.saturation
            // Oversaturation can push a component above 1: scale down instead of clipping hue.
            val max = maxOf(r, g, b)
            if (max > 1f) {
                r /= max; g /= max; b /= max
            }
            r = r.coerceAtLeast(0f) * s.brightness
            g = g.coerceAtLeast(0f) * s.brightness
            b = b.coerceAtLeast(0f) * s.brightness

            var out = Rgb(encode(r, s.gamma), encode(g, s.gamma), encode(b, s.gamma))
            val peak = maxOf(out.r, out.g, out.b)
            if (s.minBrightness > 0f && peak < s.minBrightness) {
                out = if (peak <= 0f) {
                    Rgb(s.minBrightness, s.minBrightness, s.minBrightness)
                } else {
                    val f = s.minBrightness / peak
                    Rgb(out.r * f, out.g * f, out.b * f)
                }
            }
            return out
        }

        private fun encode(linear: Float, gamma: Float): Float {
            val c = Srgb.fromLinear(linear)
            return if (gamma == 1f) c else Math.pow(c.toDouble(), gamma.toDouble()).toFloat()
        }
    }
}
