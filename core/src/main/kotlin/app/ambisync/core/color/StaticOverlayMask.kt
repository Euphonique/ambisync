package app.ambisync.core.color

import app.ambisync.core.capture.Frame
import kotlin.math.abs

/**
 * Finds bright pixels that stay unchanged while the rest of the picture moves – typically
 * channel logos, clocks or app badges – so they do not tint the lamps permanently.
 *
 * Only frames in which the picture as a whole changes are counted; a paused or static picture
 * therefore never masks anything.
 */
class StaticOverlayMask(
    /** Moving frames a pixel must stay unchanged before it is masked (~6 s at 25 fps). */
    private val requiredFrames: Int = 150,
    /** Per-pixel luminance change (0..255) still considered "unchanged". */
    private val stillTolerance: Int = 6,
    /** Only bright pixels are masked; dark static areas hardly tint the light. */
    private val minLuminance: Int = 60,
    /** Mean luminance change of the whole frame that counts as "picture is moving". */
    private val motionThreshold: Float = 2.5f,
) {
    private var width = 0
    private var height = 0
    private var previous = IntArray(0)
    private var stillCount = IntArray(0)

    /** True for pixels that should be ignored. Indexed y * width + x. */
    var masked = BooleanArray(0)
        private set

    fun update(frame: Frame) {
        val n = frame.width * frame.height
        if (frame.width != width || frame.height != height) {
            width = frame.width
            height = frame.height
            previous = IntArray(n) { -1 }
            stillCount = IntArray(n)
            masked = BooleanArray(n)
        }
        val p = frame.pixels
        val lum = IntArray(n)
        var totalChange = 0L
        for (i in 0 until n) {
            val o = i * 4
            // Fast integer luma (Rec. 601 weights).
            val l = ((p[o].toInt() and 0xFF) * 77 + (p[o + 1].toInt() and 0xFF) * 150 + (p[o + 2].toInt() and 0xFF) * 29) shr 8
            lum[i] = l
            if (previous[i] >= 0) totalChange += abs(l - previous[i])
        }
        val moving = previous[0] >= 0 && totalChange.toFloat() / n >= motionThreshold
        if (moving) {
            for (i in 0 until n) {
                val still = abs(lum[i] - previous[i]) <= stillTolerance
                stillCount[i] = if (still) (stillCount[i] + 1).coerceAtMost(requiredFrames) else 0
                masked[i] = stillCount[i] >= requiredFrames && lum[i] >= minLuminance
            }
        }
        previous = lum
    }

    fun reset() {
        width = 0
        height = 0
    }
}
