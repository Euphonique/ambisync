package app.ambisync.core.hue

import app.ambisync.core.color.ChannelColor
import app.ambisync.core.color.Rgb
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HueStreamPacketTest {
    private val id = "1a8d99cc-967b-44f2-9202-43f976c0fa6b"

    @Test
    fun `encodes header and channels`() {
        val p = HueStreamPacket.encode(id, 7, listOf(ChannelColor(3, Rgb(1f, 0f, 0.5f))))

        assertEquals(HueStreamPacket.HEADER_SIZE + 7, p.size)
        assertContentEquals("HueStream".toByteArray(), p.copyOfRange(0, 9))
        assertEquals(2, p[9].toInt())
        assertEquals(0, p[10].toInt())
        assertEquals(7, p[11].toInt())
        assertEquals(0, p[14].toInt(), "colour space RGB")
        assertEquals(id, String(p.copyOfRange(16, 52)))

        val ch = p.copyOfRange(52, 59).map { it.toInt() and 0xFF }
        assertEquals(listOf(3, 0xFF, 0xFF, 0, 0, 0x80, 0x00), ch)
    }

    @Test
    fun `limits to 20 channels`() {
        val colors = (0 until 25).map { ChannelColor(it, Rgb.BLACK) }
        assertEquals(HueStreamPacket.HEADER_SIZE + 20 * 7, HueStreamPacket.encode(id, 0, colors).size)
    }

    @Test
    fun `rejects invalid configuration id`() {
        assertFailsWith<IllegalArgumentException> { HueStreamPacket.encode("short", 0, emptyList()) }
    }
}
