package app.ambisync.core.color

import app.ambisync.core.capture.Frame

/**
 * Detects black bars (letterbox / pillarbox). A new result is only accepted after it was seen in
 * [stableFrames] consecutive frames, so fades and dark scenes do not make the bars flicker.
 */
class LetterboxDetector(
    private val blackLevel: Int = 24,
    private val stableFrames: Int = 12,
    /** Bars larger than this fraction per side are ignored (probably a dark scene, not a bar). */
    private val maxBarFraction: Float = 0.3f,
    /** Fraction of non-black pixels a line may contain and still count as black (subtitles, noise). */
    private val tolerance: Float = 0.02f,
) {
    var current: Insets = Insets.NONE
        private set

    private var candidate: Insets? = null
    private var candidateCount = 0

    fun update(frame: Frame): Insets {
        val detected = detect(frame) ?: return current
        if (detected == candidate) {
            candidateCount++
        } else {
            candidate = detected
            candidateCount = 1
        }
        if (candidateCount >= stableFrames) current = detected
        return current
    }

    fun reset() {
        current = Insets.NONE
        candidate = null
        candidateCount = 0
    }

    /** Returns null for an (almost) entirely black frame, which says nothing about bars. */
    internal fun detect(frame: Frame): Insets? {
        val w = frame.width
        val h = frame.height
        val maxRows = (h * maxBarFraction).toInt()
        val maxCols = (w * maxBarFraction).toInt()

        var top = 0
        while (top < h && isBlackRow(frame, top)) top++
        if (top == h) return null
        var bottom = 0
        while (bottom < h && isBlackRow(frame, h - 1 - bottom)) bottom++

        var left = 0
        while (left < w && isBlackColumn(frame, left, top, h - bottom)) left++
        var right = 0
        while (right < w && isBlackColumn(frame, w - 1 - right, top, h - bottom)) right++

        return Insets(
            left = if (left <= maxCols) left else 0,
            top = if (top <= maxRows) top else 0,
            right = if (right <= maxCols) right else 0,
            bottom = if (bottom <= maxRows) bottom else 0,
        )
    }

    private fun isBlackRow(frame: Frame, y: Int): Boolean {
        val allowed = (frame.width * tolerance).toInt()
        var bright = 0
        var i = y * frame.width * 4
        repeat(frame.width) {
            if (isBright(frame.pixels, i) && ++bright > allowed) return false
            i += 4
        }
        return true
    }

    private fun isBlackColumn(frame: Frame, x: Int, fromY: Int, toY: Int): Boolean {
        val rows = toY - fromY
        if (rows <= 0) return true
        val allowed = (rows * tolerance).toInt()
        var bright = 0
        for (y in fromY until toY) {
            if (isBright(frame.pixels, (y * frame.width + x) * 4) && ++bright > allowed) return false
        }
        return true
    }

    private fun isBright(p: ByteArray, i: Int): Boolean =
        (p[i].toInt() and 0xFF) > blackLevel ||
            (p[i + 1].toInt() and 0xFF) > blackLevel ||
            (p[i + 2].toInt() and 0xFF) > blackLevel
}
