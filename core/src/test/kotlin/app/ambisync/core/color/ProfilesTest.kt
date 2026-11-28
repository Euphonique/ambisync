package app.ambisync.core.color

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProfilesTest {

    @Test
    fun `hdr content always uses the hdr profile`() {
        assertEquals(ColorProfile.Hdr, ColorProfile.select(HdrMode.Hdr10, ColorProfile.Standard))
        assertEquals(ColorProfile.Hdr, ColorProfile.select(HdrMode.Hlg, ColorProfile.Calm))
    }

    @Test
    fun `game consoles always use the game profile`() {
        assertEquals(ColorProfile.Game, ColorProfile.select(HdrMode.Sdr, ColorProfile.Standard, game = true))
        assertEquals(ColorProfile.Game, ColorProfile.select(HdrMode.Hdr10, ColorProfile.Standard, game = true))
        assertEquals(0f, ColorProfile.Game.defaults().smoothingMs)
        assertEquals(ColorProfile.Game, ColorProfile.select(HdrMode.Sdr, ColorProfile.Game), "app assigned Game")
        assertEquals(ColorProfile.Game, ColorProfile.select(HdrMode.Hdr10, ColorProfile.Game), "Game wins over HDR")
    }

    @Test
    fun `sdr content uses the assigned profile`() {
        assertEquals(ColorProfile.Standard, ColorProfile.select(HdrMode.Sdr, ColorProfile.Standard))
        assertEquals(ColorProfile.Calm, ColorProfile.select(HdrMode.Sdr, ColorProfile.Calm))
        assertEquals(ColorProfile.Hdr, ColorProfile.select(HdrMode.Sdr, ColorProfile.Hdr), "app assigned HDR always uses it")
    }

    @Test
    fun `hdr profile boosts saturation more than standard`() {
        assertTrue(ColorProfile.Hdr.defaults().saturation > ColorProfile.Standard.defaults().saturation)
        assertTrue(ColorProfile.Calm.defaults().smoothingMs > ColorProfile.Standard.defaults().smoothingMs)
    }

    @Test
    fun `parses surfaceflinger dataspaces`() {
        val pq = "isOpaque=true hasProtectedContent=false dataspace=BT2020_ITU_PQ (298188800) hdr metadata types=7"
        assertEquals(HdrMode.Hdr10, HdrDetection.parse(pq))
        assertEquals(HdrMode.Hdr10, HdrDetection.parse("dataspace=BT2020_PQ (163971072)"))
        assertEquals(HdrMode.Hlg, HdrDetection.parse("dataspace=BT2020_HLG (168165376)"))
        assertEquals(HdrMode.Sdr, HdrDetection.parse("dataspace=UNKNOWN (0) ... dataspace=SRGB (142671872)"))
    }
}
