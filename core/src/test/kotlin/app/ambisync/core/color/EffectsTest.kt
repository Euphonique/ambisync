package app.ambisync.core.color

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EffectsTest {

    // --- Scene cuts ---

    @Test
    fun `hard cut is detected, slow fade is not`() {
        val d = SceneCutDetector()
        assertFalse(d.update(frame(160, 90) { _, _ -> BLUE }), "first frame is never a cut")
        assertTrue(d.update(frame(160, 90) { _, _ -> RED }), "blue -> red is a cut")

        val fade = SceneCutDetector()
        var level = 0x40
        fade.update(frame(160, 90) { _, _ -> grey(level) })
        repeat(10) {
            level += 8
            assertFalse(fade.update(frame(160, 90) { _, _ -> grey(level) }), "small steps are a fade")
        }
    }

    @Test
    fun `engine reports cuts only when enabled`() {
        val ch = listOf(ChannelPosition(0, -1.0, 0.0, 0.0))
        val on = ColorEngine(ch, ColorSettings(sceneCuts = true))
        on.process(frame(160, 90) { _, _ -> BLUE })
        on.process(frame(160, 90) { _, _ -> RED })
        assertTrue(on.lastFrameWasCut)

        val off = ColorEngine(ch, ColorSettings(sceneCuts = false))
        off.process(frame(160, 90) { _, _ -> BLUE })
        off.process(frame(160, 90) { _, _ -> RED })
        assertFalse(off.lastFrameWasCut)
    }

    @Test
    fun `smoother snaps to targets`() {
        val s = ColorSmoother(timeConstantMs = 1_000f)
        s.setTargets(listOf(ChannelColor(0, Rgb.BLACK)))
        s.step(20f)
        s.setTargets(listOf(ChannelColor(0, Rgb(1f, 0f, 0f))))
        s.snap()
        assertEquals(1f, s.step(20f).single().color.r, 0.001f)
    }

    // --- Vivid colour ---

    @Test
    fun `vivid mode picks the saturated hue instead of a grey mix`() {
        // Left half red, right half grey: average is a pale pink, vivid is red.
        val f = frame(160, 90) { x, _ -> if (x < 80) RED else GREY }
        val region = PixelRect(0, 0, 160, 90)
        val engine = ColorEngine(emptyList())
        val avg = engine.averageLinear(f, region)
        val vivid = engine.vividLinear(f, region)
        assertTrue(avg[1] > 0.1f, "average contains grey")
        assertEquals(1f, vivid[0], 0.01f)
        assertEquals(0f, vivid[1], 0.01f)
    }

    @Test
    fun `vivid mode falls back to average for grey regions`() {
        val f = frame(160, 90) { _, _ -> GREY }
        val region = PixelRect(0, 0, 160, 90)
        val engine = ColorEngine(emptyList())
        val vivid = engine.vividLinear(f, region)
        val avg = engine.averageLinear(f, region)
        assertEquals(avg[0], vivid[0], 0.001f)
    }

    // --- Static overlays ---

    @Test
    fun `static bright logo is masked while the picture moves`() {
        val mask = StaticOverlayMask(requiredFrames = 20)
        // Moving background (alternating colours), constant white logo top-right (x>=140, y<10).
        repeat(30) { n ->
            val bg = if (n % 2 == 0) BLUE else GREEN
            mask.update(frame(160, 90) { x, y -> if (x >= 140 && y < 10) 0xFFFFFF else bg })
        }
        assertTrue(mask.masked[5 * 160 + 150], "logo pixel masked")
        assertFalse(mask.masked[50 * 160 + 50], "moving background not masked")
    }

    @Test
    fun `static picture masks nothing`() {
        val mask = StaticOverlayMask(requiredFrames = 5)
        repeat(20) { mask.update(frame(160, 90) { x, _ -> if (x < 20) 0xFFFFFF else BLUE }) }
        assertFalse(mask.masked.any { it })
    }

    @Test
    fun `masked logo no longer tints the region`() {
        val logo = BooleanArray(160 * 90) { i -> i % 160 >= 140 && i / 160 < 10 }
        val f = frame(160, 90) { x, y -> if (x >= 140 && y < 10) 0xFFFFFF else BLUE }
        val region = PixelRect(120, 0, 160, 30)
        val engine = ColorEngine(emptyList())
        val withMask = engine.averageLinear(f, region, logo)
        val without = engine.averageLinear(f, region)
        assertEquals(0f, withMask[0], 0.001f, "only blue left")
        assertTrue(without[0] > 0.1f, "white logo raises red without the mask")
    }

    // --- Channel roles ---

    @Test
    fun `room lights take the dimmed whole-picture colour, off stays dark`() {
        val left = ChannelPosition(0, -1.0, 0.8, 0.0)
        val ceiling = ChannelPosition(1, 0.0, 0.0, 1.0)
        val lamp = ChannelPosition(2, 0.5, 0.0, 0.0)
        val engine = ColorEngine(listOf(left, ceiling, lamp), ColorSettings(saturation = 1f, sceneCuts = false, ignoreStaticOverlays = false))
        engine.roles = mapOf(1 to ChannelRole.Room, 2 to ChannelRole.Off)
        engine.room = RoomLightSettings(brightness = 0.5f)
        // Left half red, right half blue: the left lamp is red, the room light a dimmed mix.
        val colors = engine.process(frame(160, 90) { x, _ -> if (x < 80) RED else BLUE }).associate { it.channelId to it.color }
        assertTrue(colors.getValue(0).r > 0.9f && colors.getValue(0).b < 0.1f)
        val room = colors.getValue(1)
        assertTrue(room.r > 0.2f && room.b > 0.2f, "mix of both halves: $room")
        assertTrue(room.r < 0.8f, "dimmed: $room")
        assertEquals(Rgb.BLACK, colors.getValue(2))
    }

    @Test
    fun `role suggestion uses ceiling height and distance to the TV`() {
        assertEquals(ChannelRole.Ambilight, ChannelRole.suggest(ChannelPosition(0, -0.4, 0.8, 0.2)), "strip behind the TV")
        assertEquals(ChannelRole.Room, ChannelRole.suggest(ChannelPosition(1, 0.0, 0.5, 0.9)), "ceiling")
        assertEquals(ChannelRole.Room, ChannelRole.suggest(ChannelPosition(2, 0.8, -0.5, 0.0)), "back of the room")
    }

    @Test
    fun `room channels are not snapped on cuts and fade slower`() {
        val s = ColorSmoother(timeConstantMs = 100f)
        s.perChannelMs = mapOf(1 to 1_500f)
        s.setTargets(listOf(ChannelColor(0, Rgb.BLACK), ChannelColor(1, Rgb.BLACK)))
        s.step(20f)
        s.setTargets(listOf(ChannelColor(0, Rgb(1f, 1f, 1f)), ChannelColor(1, Rgb(1f, 1f, 1f))))
        s.snap()
        val out = s.step(20f).associate { it.channelId to it.color.r }
        assertEquals(1f, out.getValue(0), 0.001f)
        assertTrue(out.getValue(1) < 0.05f, "room light fades slowly: ${out.getValue(1)}")
    }

    // --- Calibration gains ---

    @Test
    fun `gains scale and clamp`() {
        val c = ChannelGains(r = 0.8f, g = 1f, b = 1.5f).apply(Rgb(1f, 0.5f, 0.8f))
        assertEquals(0.8f, c.r, 0.001f)
        assertEquals(0.5f, c.g, 0.001f)
        assertEquals(1f, c.b, 0.001f)
    }

    private fun grey(level: Int) = (level shl 16) or (level shl 8) or level
}
