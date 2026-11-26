package app.ambisync.core.capture

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class FrameReaderTest {

    private fun stream(block: DataOutputStream.() -> Unit): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use(block)
        return ByteArrayInputStream(bytes.toByteArray())
    }

    private fun DataOutputStream.handshake(magic: Int = FrameProtocol.MAGIC) {
        writeInt(magic)
        writeInt(FrameProtocol.VERSION)
        writeInt(FrameProtocol.FORMAT_RGBA_8888)
    }

    private fun DataOutputStream.frame(w: Int, h: Int, ts: Long, fill: Byte) {
        writeInt(w)
        writeInt(h)
        writeLong(ts)
        writeInt(w * h * 4)
        write(ByteArray(w * h * 4) { fill })
    }

    @Test
    fun `reads handshake and frames until clean EOF`() {
        val reader = FrameReader(stream {
            handshake()
            frame(4, 2, 1_000L, 7)
            frame(4, 2, 2_000L, 9)
        })

        assertEquals(Handshake(1, FrameProtocol.FORMAT_RGBA_8888), reader.readHandshake())

        val first = reader.readFrame()!!
        assertEquals(4, first.width)
        assertEquals(2, first.height)
        assertEquals(1_000L, first.timestampNanos)
        assertContentEquals(ByteArray(32) { 7 }, first.pixels)

        val second = reader.readFrame(reuse = first.pixels)!!
        assertSame(first.pixels, second.pixels, "buffer should be reused")
        assertEquals(2_000L, second.timestampNanos)

        assertNull(reader.readFrame())
    }

    @Test
    fun `rejects bad magic`() {
        val reader = FrameReader(stream { handshake(magic = 0x12345678) })
        assertFailsWith<ProtocolException> { reader.readHandshake() }
    }

    @Test
    fun `rejects inconsistent payload length`() {
        val reader = FrameReader(stream {
            writeInt(4); writeInt(2); writeLong(0); writeInt(10)
        })
        assertFailsWith<ProtocolException> { reader.readFrame() }
    }

    @Test
    fun `rejects oversized frames`() {
        val reader = FrameReader(stream {
            writeInt(10_000); writeInt(10_000); writeLong(0); writeInt(0)
        })
        assertFailsWith<ProtocolException> { reader.readFrame() }
    }
}
