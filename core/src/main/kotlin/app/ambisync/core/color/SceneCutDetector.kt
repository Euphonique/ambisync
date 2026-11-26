package app.ambisync.core.color

import app.ambisync.core.capture.Frame
import kotlin.math.abs

/**
 * Detects hard scene cuts by comparing a coarse grid of the picture with the previous frame.
 * Fades and camera pans change the grid gradually and are not reported as cuts.
 */
class SceneCutDetector(
    private val cols: Int = 8,
    private val rows: Int = 4,
    /** Mean absolute change of the grid cells (0..1, gamma encoded) that counts as a cut. */
    private val threshold: Float = 0.2f,
) {
    private var previous: FloatArray? = null

    /** Returns true if [frame] starts a new scene. The very first frame is not a cut. */
    fun update(frame: Frame): Boolean {
        val grid = grid(frame)
        val prev = previous
        previous = grid
        if (prev == null || prev.size != grid.size) return false
        var diff = 0f
        for (i in grid.indices) diff += abs(grid[i] - prev[i])
        return diff / grid.size >= threshold
    }

    fun reset() {
        previous = null
    }

    /** Mean R, G, B per cell, 0..1. */
    private fun grid(frame: Frame): FloatArray {
        val out = FloatArray(cols * rows * 3)
        val p = frame.pixels
        for (cy in 0 until rows) for (cx in 0 until cols) {
            val x0 = cx * frame.width / cols
            val x1 = (cx + 1) * frame.width / cols
            val y0 = cy * frame.height / rows
            val y1 = (cy + 1) * frame.height / rows
            var r = 0L
            var g = 0L
            var b = 0L
            // Sample every second pixel: plenty for a cut decision, half the work.
            var n = 0
            for (y in y0 until y1 step 2) {
                var i = (y * frame.width + x0) * 4
                for (x in x0 until x1 step 2) {
                    r += p[i].toInt() and 0xFF
                    g += p[i + 1].toInt() and 0xFF
                    b += p[i + 2].toInt() and 0xFF
                    n++
                    i += 8
                }
            }
            val k = (cy * cols + cx) * 3
            if (n > 0) {
                out[k] = r / (255f * n)
                out[k + 1] = g / (255f * n)
                out[k + 2] = b / (255f * n)
            }
        }
        return out
    }
}
