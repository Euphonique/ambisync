package app.ambisync.core.color

import app.ambisync.core.capture.Frame

/** Builds RGBA frames for tests. */
internal fun frame(w: Int, h: Int, color: (x: Int, y: Int) -> Int): Frame {
    val p = ByteArray(w * h * 4)
    for (y in 0 until h) for (x in 0 until w) {
        val c = color(x, y)
        val i = (y * w + x) * 4
        p[i] = (c shr 16).toByte()
        p[i + 1] = (c shr 8).toByte()
        p[i + 2] = c.toByte()
        p[i + 3] = 0xFF.toByte()
    }
    return Frame(w, h, 0, p)
}

internal const val RED = 0xFF0000
internal const val BLUE = 0x0000FF
internal const val GREEN = 0x00FF00
internal const val BLACK = 0x000000
internal const val GREY = 0x808080
