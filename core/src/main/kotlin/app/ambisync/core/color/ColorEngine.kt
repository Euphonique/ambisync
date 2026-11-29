package app.ambisync.core.color

import app.ambisync.core.capture.Frame

/**
 * Turns captured frames into one target colour per Hue channel:
 * letterbox removal → static overlay mask → region per channel → average or vivid colour
 * (linear light) → saturation / brightness. Also reports hard scene cuts ([lastFrameWasCut]).
 * Smoothing over time happens separately in [ColorSmoother], driven by the send loop,
 * because frames only arrive when the picture changes.
 */
class ColorEngine(
    channels: List<ChannelPosition>,
    settings: ColorSettings = ColorSettings(),
) {
    @Volatile var settings: ColorSettings = settings

    /** Role per channel id; channels not listed are [ChannelRole.Ambilight]. */
    @Volatile var roles: Map<Int, ChannelRole> = emptyMap()

    @Volatile var room: RoomLightSettings = RoomLightSettings()
    private val channels = channels.toList()
    private val letterbox = LetterboxDetector(settings.blackLevel)
    private val cuts = SceneCutDetector()
    private val overlays = StaticOverlayMask()

    /** True if the last processed frame started a new scene (lamps should jump, not fade). */
    var lastFrameWasCut = false
        private set

    private var cachedKey: Any? = null
    private var cachedRegions: Map<Int, PixelRect> = emptyMap()

    val insets: Insets get() = letterbox.current

    fun process(frame: Frame): List<ChannelColor> {
        val s = settings
        lastFrameWasCut = s.sceneCuts && cuts.update(frame)
        val mask = if (s.ignoreStaticOverlays) overlays.also { it.update(frame) }.masked else null
        val insets = letterbox.update(frame)
        val area = PixelRect(insets.left, insets.top, frame.width - insets.right, frame.height - insets.bottom)
        val key = Triple(area, frame.width to frame.height, s.edgeDepth to s.regionSpan)
        if (key != cachedKey) {
            cachedRegions = ZoneMapper.regions(channels, area, s)
            cachedKey = key
        }
        val roles = roles
        // Room lights share one whole-picture colour, computed only if needed.
        val roomColor by lazy {
            val linear = when (s.colorMode) {
                ColorMode.Average -> averageLinear(frame, area, mask)
                ColorMode.Vivid -> vividLinear(frame, area, mask)
            }
            adjust(linear, s.copy(brightness = s.brightness * room.brightness))
        }
        return channels.map { ch ->
            when (roles[ch.id] ?: ChannelRole.Ambilight) {
                ChannelRole.Off -> ChannelColor(ch.id, Rgb.BLACK)
                ChannelRole.Room -> ChannelColor(ch.id, roomColor)
                ChannelRole.Ambilight -> {
                    val rect = cachedRegions.getValue(ch.id)
                    val linear = when (s.colorMode) {
                        ColorMode.Average -> averageLinear(frame, rect, mask)
                        ColorMode.Vivid -> vividLinear(frame, rect, mask)
                    }
                    ChannelColor(ch.id, adjust(linear, s))
                }
            }
        }
    }

    /**
     * Mean colour of [rect] in linear light, components 0..1. Pixels in [mask] are skipped unless
     * they make up most of the region (then the mask is probably wrong and everything counts).
     */
    internal fun averageLinear(frame: Frame, rect: PixelRect, mask: BooleanArray? = null): FloatArray {
        if (rect.isEmpty) return floatArrayOf(0f, 0f, 0f)
        val useMask = mask != null && maskedShare(frame, rect, mask) < 0.5f
        val lut = Srgb.toLinear
        val p = frame.pixels
        var r = 0f
        var g = 0f
        var b = 0f
        var n = 0
        for (y in rect.top until rect.bottom) {
            var idx = y * frame.width + rect.left
            for (x in rect.left until rect.right) {
                if (!useMask || !mask!![idx]) {
                    val i = idx * 4
                    r += lut[p[i].toInt() and 0xFF]
                    g += lut[p[i + 1].toInt() and 0xFF]
                    b += lut[p[i + 2].toInt() and 0xFF]
                    n++
                }
                idx++
            }
        }
        if (n == 0) return floatArrayOf(0f, 0f, 0f)
        return floatArrayOf(r / n, g / n, b / n)
    }

    /**
     * The dominant saturated hue of the region: pixels are binned by hue, weighted by saturation
     * and brightness, and the strongest bin is averaged. Falls back to the plain average for
     * (nearly) grey regions.
     */
    internal fun vividLinear(frame: Frame, rect: PixelRect, mask: BooleanArray? = null): FloatArray {
        if (rect.isEmpty) return floatArrayOf(0f, 0f, 0f)
        val useMask = mask != null && maskedShare(frame, rect, mask) < 0.5f
        val lut = Srgb.toLinear
        val p = frame.pixels
        val weight = FloatArray(HUE_BINS)
        val sumR = FloatArray(HUE_BINS)
        val sumG = FloatArray(HUE_BINS)
        val sumB = FloatArray(HUE_BINS)
        var totalWeight = 0f
        var count = 0
        for (y in rect.top until rect.bottom) {
            var idx = y * frame.width + rect.left
            for (x in rect.left until rect.right) {
                if (!useMask || !mask!![idx]) {
                    val i = idx * 4
                    val r8 = p[i].toInt() and 0xFF
                    val g8 = p[i + 1].toInt() and 0xFF
                    val b8 = p[i + 2].toInt() and 0xFF
                    val max = maxOf(r8, g8, b8)
                    val min = minOf(r8, g8, b8)
                    count++
                    if (max > 0) {
                        val chroma = max - min
                        val w = (chroma / 255f) * (chroma / max.toFloat()) * (max / 255f)
                        if (w > 0f) {
                            val bin = hueBin(r8, g8, b8, max, chroma)
                            weight[bin] += w
                            sumR[bin] += lut[r8] * w
                            sumG[bin] += lut[g8] * w
                            sumB[bin] += lut[b8] * w
                            totalWeight += w
                        }
                    }
                }
                idx++
            }
        }
        // Mostly grey / dark region: a "vivid" hue would be noise.
        if (count == 0 || totalWeight / count < VIVID_MIN_WEIGHT) return averageLinear(frame, rect, mask)
        val best = weight.indices.maxBy { weight[it] }
        val w = weight[best]
        return floatArrayOf(sumR[best] / w, sumG[best] / w, sumB[best] / w)
    }

    private fun maskedShare(frame: Frame, rect: PixelRect, mask: BooleanArray): Float {
        if (mask.size != frame.width * frame.height) return 1f
        var m = 0
        for (y in rect.top until rect.bottom) {
            var idx = y * frame.width + rect.left
            for (x in rect.left until rect.right) {
                if (mask[idx]) m++
                idx++
            }
        }
        return m.toFloat() / (rect.width * rect.height)
    }

    private fun hueBin(r: Int, g: Int, b: Int, max: Int, chroma: Int): Int {
        val h = when (max) {
            r -> ((g - b).toFloat() / chroma).let { if (it < 0) it + 6 else it }
            g -> (b - r).toFloat() / chroma + 2
            else -> (r - g).toFloat() / chroma + 4
        } / 6f
        return (h * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
    }

    companion object {
        private const val HUE_BINS = 12
        private const val VIVID_MIN_WEIGHT = 0.02f

        /** Linear luminance from which saturation boost and colour are applied fully (≈ sRGB 0.19). */
        private const val DARK_FULL = 0.03f

        /** Linear luminance below which colours are mostly neutralised (≈ sRGB 0.05). */
        private const val DARK_NONE = 0.003f

        /** Share of the colour that very dark pixels keep. */
        private const val DARK_MIN_CHROMA = 0.3f

        /** Saturation, brightness and gamma in linear light; returns gamma-encoded sRGB. */
        fun adjust(linear: FloatArray, s: ColorSettings): Rgb {
            var r = linear[0]
            var g = linear[1]
            var b = linear[2]
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            // Dark scenes: films often have bluish blacks. Boosting their saturation (HDR profile)
            // and showing them on lamps turns near-black into a clearly visible blue. So in the dark
            // there is no saturation boost and the remaining tint is pulled towards grey.
            val t = ((lum - DARK_NONE) / (DARK_FULL - DARK_NONE)).coerceIn(0f, 1f)
            val k = t * t * (3 - 2 * t) // smoothstep
            val saturation = 1f + (s.saturation - 1f) * k
            val chroma = saturation * (DARK_MIN_CHROMA + (1f - DARK_MIN_CHROMA) * k)
            r = lum + (r - lum) * chroma
            g = lum + (g - lum) * chroma
            b = lum + (b - lum) * chroma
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
