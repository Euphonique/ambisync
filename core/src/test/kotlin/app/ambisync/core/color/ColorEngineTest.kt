package app.ambisync.core.color

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorEngineTest {

    private val neutral = ColorSettings(saturation = 1f, smoothingMs = 0f)
    private val left = ChannelPosition(0, -1.0, 0.8, 0.0)
    private val right = ChannelPosition(1, 1.0, 0.8, 0.0)
    private val top = ChannelPosition(2, 0.0, 0.8, 1.0)
    private val center = ChannelPosition(3, 0.0, 0.8, 0.0)

    private fun assertRgb(expected: Rgb, actual: Rgb, eps: Float = 0.02f) {
        assertTrue(
            abs(expected.r - actual.r) < eps && abs(expected.g - actual.g) < eps && abs(expected.b - actual.b) < eps,
            "expected $expected, got $actual",
        )
    }

    @Test
    fun `left and right lamps take the colour of their screen side`() {
        val f = frame(160, 90) { x, _ -> if (x < 80) RED else BLUE }
        val colors = ColorEngine(listOf(left, right), neutral).process(f).associate { it.channelId to it.color }
        assertRgb(Rgb(1f, 0f, 0f), colors.getValue(0))
        assertRgb(Rgb(0f, 0f, 1f), colors.getValue(1))
    }

    @Test
    fun `positions are normalised so a narrow strip still reaches the corners`() {
        // Gradient strip spanning only ±0.6: its top-right channel must sample the top-right corner.
        val strip = listOf(
            ChannelPosition(0, -0.6, 0.8, 0.0),
            ChannelPosition(1, 0.6, 0.8, 0.6),
            ChannelPosition(2, 0.6, 0.8, -0.6),
        )
        val area = PixelRect(0, 0, 160, 90)
        val regions = ZoneMapper.regions(strip, area, neutral)
        assertEquals(0, regions.getValue(0).left)
        assertEquals(160, regions.getValue(1).right)
        assertEquals(0, regions.getValue(1).top)
        assertEquals(90, regions.getValue(2).bottom)
    }

    @Test
    fun `top lamp samples the top edge`() {
        val f = frame(160, 90) { _, y -> if (y < 20) GREEN else BLACK }
        val colors = ColorEngine(listOf(top), neutral).process(f)
        assertRgb(Rgb(0f, 1f, 0f), colors.single().color)
    }

    @Test
    fun `centre lamp averages the whole picture in linear light`() {
        val f = frame(160, 90) { x, _ -> if (x < 80) 0xFFFFFF else BLACK }
        val c = ColorEngine(listOf(center), neutral).process(f).single().color
        // 50 % linear light is about 0.735 in sRGB, not 0.5.
        assertEquals(0.735f, c.r, 0.01f)
    }

    @Test
    fun `letterbox bars are excluded once stable`() {
        // Red picture between black bars; the top lamp must end up red, not black.
        val f = frame(160, 90) { _, y -> if (y < 12 || y >= 78) BLACK else RED }
        val engine = ColorEngine(listOf(top), neutral)
        var color = Rgb.BLACK
        repeat(15) { color = engine.process(f).single().color }
        assertRgb(Rgb(1f, 0f, 0f), color)
        assertEquals(Insets(0, 12, 0, 12), engine.insets)
    }

    @Test
    fun `saturation boost keeps grey grey and strengthens colours`() {
        val s = neutral.copy(saturation = 1.5f)
        val grey = ColorEngine.adjust(floatArrayOf(0.2f, 0.2f, 0.2f), s)
        assertRgb(ColorEngine.adjust(floatArrayOf(0.2f, 0.2f, 0.2f), neutral), grey, 0.001f)

        val muted = floatArrayOf(0.4f, 0.2f, 0.2f)
        val boosted = ColorEngine.adjust(muted, s)
        val plain = ColorEngine.adjust(muted, neutral)
        assertTrue(boosted.r - boosted.g > plain.r - plain.g)
    }

    @Test
    fun `dark bluish colours are not boosted into a visible blue`() {
        // Near-black with a blue tint, as in dark film scenes (linear light).
        val darkBlue = floatArrayOf(0.002f, 0.003f, 0.012f)
        val hdr = neutral.copy(saturation = 1.4f)
        val out = ColorEngine.adjust(darkBlue, hdr)
        val plain = Srgb.fromLinear(0.0032f) // roughly its luminance as neutral grey
        // Blue must stay close to the other channels instead of dominating.
        assertTrue(out.b - out.r < 0.08f, "blue tint too strong: $out")
        assertTrue(out.b < plain + 0.1f)
    }

    @Test
    fun `bright colours keep their full saturation boost`() {
        val bright = floatArrayOf(0.4f, 0.2f, 0.2f)
        val boosted = ColorEngine.adjust(bright, neutral.copy(saturation = 1.4f))
        val plain = ColorEngine.adjust(bright, neutral)
        assertTrue(boosted.r - boosted.g > plain.r - plain.g + 0.02f)
    }

    @Test
    fun `minimum brightness lifts black`() {
        val c = ColorEngine.adjust(floatArrayOf(0f, 0f, 0f), neutral.copy(minBrightness = 0.1f))
        assertRgb(Rgb(0.1f, 0.1f, 0.1f), c, 0.001f)
    }

    @Test
    fun `smoother converges and respects time constant`() {
        val s = ColorSmoother(timeConstantMs = 100f)
        s.setTargets(listOf(ChannelColor(0, Rgb.BLACK)))
        s.step(20f)
        s.setTargets(listOf(ChannelColor(0, Rgb(1f, 1f, 1f))))
        val afterOneTau = (1..5).map { s.step(20f) }.last().single().color.r
        // Two-stage fade: after one time constant about as far as a single exponential (63 %).
        assertTrue(afterOneTau in 0.55f..0.75f, "after one time constant: $afterOneTau")
        repeat(100) { s.step(20f) }
        assertEquals(1f, s.step(20f).single().color.r, 0.001f)
    }
}
