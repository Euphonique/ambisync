package app.ambisync.core.hue

import app.ambisync.core.color.ChannelColor

/**
 * Hue Entertainment API v2 ("HueStream" 2.0) message with RGB colours, 16 bit per component.
 *
 * Layout: "HueStream" | version 2.0 | sequence | 2 reserved | colour space (0 = RGB) | reserved |
 * entertainment configuration id (36 ASCII chars) | per channel: id (1) + R, G, B (2 each, big-endian).
 */
object HueStreamPacket {
    const val MAX_CHANNELS = 20
    private val PROTOCOL = "HueStream".toByteArray(Charsets.US_ASCII)
    const val HEADER_SIZE = 16 + 36
    const val CHANNEL_SIZE = 7

    fun encode(configurationId: String, sequence: Int, colors: List<ChannelColor>): ByteArray {
        val id = configurationId.toByteArray(Charsets.US_ASCII)
        require(id.size == 36) { "Entertainment configuration id must be a 36 character UUID" }
        val channels = colors.take(MAX_CHANNELS)
        val out = ByteArray(HEADER_SIZE + channels.size * CHANNEL_SIZE)
        PROTOCOL.copyInto(out, 0)
        out[9] = 0x02 // major version
        out[10] = 0x00 // minor version
        out[11] = sequence.toByte()
        // 12, 13 reserved; 14 colour space RGB = 0; 15 reserved
        id.copyInto(out, 16)
        var i = HEADER_SIZE
        for (c in channels) {
            out[i++] = c.channelId.toByte()
            i = put16(out, i, c.color.r)
            i = put16(out, i, c.color.g)
            i = put16(out, i, c.color.b)
        }
        return out
    }

    private fun put16(out: ByteArray, at: Int, value: Float): Int {
        val v = (value.coerceIn(0f, 1f) * 65535f + 0.5f).toInt()
        out[at] = (v shr 8).toByte()
        out[at + 1] = v.toByte()
        return at + 2
    }
}
