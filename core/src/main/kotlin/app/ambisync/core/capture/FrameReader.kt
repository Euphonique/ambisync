package app.ambisync.core.capture

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

data class Handshake(val version: Int, val pixelFormat: Int)

/**
 * A single captured frame. [pixels] is tightly packed RGBA (see [FrameProtocol.FORMAT_RGBA_8888]).
 */
class Frame(
    val width: Int,
    val height: Int,
    val timestampNanos: Long,
    val pixels: ByteArray,
)

class ProtocolException(message: String) : IOException(message)

/**
 * Reads the capture helper stream. Not thread-safe; use one reader per connection.
 */
class FrameReader(input: InputStream) {
    private val input = DataInputStream(input.buffered(64 * 1024))

    fun readHandshake(): Handshake {
        val magic = input.readInt()
        if (magic != FrameProtocol.MAGIC) {
            throw ProtocolException("Bad magic 0x%08x".format(magic))
        }
        val version = input.readInt()
        if (version != FrameProtocol.VERSION) {
            throw ProtocolException("Unsupported protocol version $version")
        }
        val format = input.readInt()
        if (format != FrameProtocol.FORMAT_RGBA_8888) {
            throw ProtocolException("Unsupported pixel format $format")
        }
        return Handshake(version, format)
    }

    /**
     * Reads the next frame, or returns null if the stream ended cleanly between frames.
     * [reuse] is used as pixel buffer if it has the right size, avoiding allocations per frame.
     */
    fun readFrame(reuse: ByteArray? = null): Frame? {
        val width = try {
            input.readInt()
        } catch (e: EOFException) {
            return null
        }
        val height = input.readInt()
        val timestamp = input.readLong()
        val length = input.readInt()

        if (width !in 1..FrameProtocol.MAX_DIMENSION || height !in 1..FrameProtocol.MAX_DIMENSION) {
            throw ProtocolException("Invalid frame size ${width}x$height")
        }
        if (length != width * height * 4) {
            throw ProtocolException("Payload length $length does not match ${width}x$height RGBA")
        }

        val pixels = if (reuse != null && reuse.size == length) reuse else ByteArray(length)
        input.readFully(pixels)
        return Frame(width, height, timestamp, pixels)
    }
}
