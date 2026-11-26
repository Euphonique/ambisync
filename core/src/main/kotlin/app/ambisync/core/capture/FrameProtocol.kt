package app.ambisync.core.capture

/**
 * Wire format between the capture helper (shell process) and its client.
 * Documented in docs/protocol.md; the helper side lives in capture-helper (Java)
 * and must be kept in sync with these constants.
 *
 * All integers are big-endian.
 *
 * Handshake (helper -> client, once):  magic:int32 ("AMBI"), version:int32, pixelFormat:int32
 * Frame (helper -> client, repeated):  width:int32, height:int32, timestampNanos:int64,
 *                                      payloadLength:int32, payload:bytes
 *
 * Frames are only sent when the screen content changes, so a static picture
 * produces no traffic. Clients must keep the last frame.
 */
object FrameProtocol {
    const val MAGIC: Int = 0x414D4249 // "AMBI"
    const val VERSION: Int = 1

    /** Tightly packed RGBA, 4 bytes per pixel, rows without padding. */
    const val FORMAT_RGBA_8888: Int = 1

    const val HANDSHAKE_SIZE: Int = 12
    const val FRAME_HEADER_SIZE: Int = 20

    /** Sanity limit: the helper is meant for tiny frames (e.g. 160x90). */
    const val MAX_DIMENSION: Int = 1920
}
