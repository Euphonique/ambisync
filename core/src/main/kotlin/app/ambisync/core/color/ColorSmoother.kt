package app.ambisync.core.color

import kotlin.math.abs
import kotlin.math.exp

/**
 * Smooths the colours between the (sometimes sparse) measurements and the send loop, which
 * advances it at a fixed rate. Works in sRGB space, which looks even to the eye for fades.
 * Thread-safe.
 *
 * Two stages per channel and colour component:
 * 1. **Prediction** (alpha-beta filter, the steady-state form of a position/velocity Kalman filter):
 *    every measurement updates the colour and its rate of change; between measurements the target
 *    continues along that trend instead of stepping. Matters most at low capture rates (5/s while a
 *    video plays). Large jumps (cuts) reset the trend, so it never overshoots after a cut.
 * 2. **Two-stage fade** towards that target: a fast stage (1/5 of the time constant) followed by a
 *    soft one (4/5): the light starts moving at once and settles gently, without snapping. Together
 *    they take about as long as the single exponential fade used before.
 *
 * @param clockMs monotonic time in milliseconds (injectable for tests).
 */
class ColorSmoother(
    @Volatile var timeConstantMs: Float = 100f,
    private val clockMs: () -> Double = { System.nanoTime() / 1e6 },
) {
    /** Channels with their own (usually slower) time constant, e.g. room lights. */
    @Volatile var perChannelMs: Map<Int, Float> = emptyMap()

    /** Prediction between measurements on/off (off: the target is simply the last measurement). */
    @Volatile var predict: Boolean = true

    private class Track(color: Rgb, var atMs: Double) {
        val value = floatArrayOf(color.r, color.g, color.b)
        /** Last measurement: once the trend has run out (e.g. a still picture sends no frames), the target. */
        val measured = floatArrayOf(color.r, color.g, color.b)
        val rate = FloatArray(3) // per millisecond
        val fast = floatArrayOf(color.r, color.g, color.b)
        val soft = floatArrayOf(color.r, color.g, color.b)
        /** Usual time between measurements, for the extrapolation limit. */
        var intervalMs = 100.0
    }

    private val tracks = LinkedHashMap<Int, Track>()

    @Synchronized
    fun setTargets(colors: List<ChannelColor>) {
        val now = clockMs()
        for (c in colors) {
            val t = tracks[c.channelId]
            if (t == null) {
                tracks[c.channelId] = Track(c.color, now)
                continue
            }
            val dt = (now - t.atMs).coerceAtLeast(1.0)
            t.intervalMs = t.intervalMs * 0.8 + dt.coerceAtMost(1_000.0) * 0.2
            val z = floatArrayOf(c.color.r, c.color.g, c.color.b)
            val jump = (0..2).maxOf { abs(z[it] - (t.value[it] + t.rate[it] * dt.toFloat())) }
            for (k in 0..2) {
                t.measured[k] = z[k]
                if (!predict || jump > CUT_JUMP || dt > MAX_GAP_MS) {
                    // A cut or a long pause: start a new trend from the measurement.
                    t.value[k] = z[k]
                    t.rate[k] = 0f
                } else {
                    val predicted = t.value[k] + t.rate[k] * dt.toFloat()
                    val residual = z[k] - predicted
                    t.value[k] = predicted + ALPHA * residual
                    t.rate[k] = (t.rate[k] + BETA * residual / dt.toFloat()).coerceIn(-MAX_RATE, MAX_RATE)
                }
            }
            t.atMs = now
        }
    }

    /** Jump to the targets immediately (scene cut). Channels with their own time constant keep fading. */
    @Synchronized
    fun snap() {
        val own = perChannelMs
        for ((id, t) in tracks) {
            for (k in 0..2) t.rate[k] = 0f
            if (id in own) continue
            for (k in 0..2) {
                t.fast[k] = t.value[k]
                t.soft[k] = t.value[k]
            }
        }
    }

    @Synchronized
    fun step(dtMs: Float): List<ChannelColor> {
        val now = clockMs()
        val own = perChannelMs
        return tracks.map { (id, t) ->
            val tau = own[id] ?: timeConstantMs
            val aFast = alphaFor(tau * FAST_SHARE, dtMs)
            val aSoft = alphaFor(tau * (1 - FAST_SHARE), dtMs)
            // Continue the trend, but at most a little beyond the usual measurement interval. After
            // that no new frame came (still picture): head for the last measurement itself.
            val since = now - t.atMs
            val trend = predict && since <= minOf(MAX_AHEAD_MS, t.intervalMs * 1.5)
            for (k in 0..2) {
                val target = if (trend) (t.value[k] + t.rate[k] * since.toFloat()).coerceIn(0f, 1f) else t.measured[k]
                t.fast[k] += (target - t.fast[k]) * aFast
                t.soft[k] += (t.fast[k] - t.soft[k]) * aSoft
            }
            ChannelColor(id, Rgb(t.soft[0], t.soft[1], t.soft[2]))
        }
    }

    private fun alphaFor(timeConstantMs: Float, dtMs: Float): Float =
        if (timeConstantMs <= 0f) 1f else (1 - exp(-dtMs / timeConstantMs)).coerceIn(0f, 1f)

    private companion object {
        /** Share of the time constant for the fast stage of the fade. */
        const val FAST_SHARE = 0.2f

        /** Filter gains: how much a measurement corrects the colour, and its rate of change. */
        const val ALPHA = 0.6f
        const val BETA = 0.15f

        /** A change larger than this (0..1) between prediction and measurement counts as a cut. */
        const val CUT_JUMP = 0.25f

        /** At most a full fade (0 → 1) in 300 ms. */
        const val MAX_RATE = 1f / 300f

        /** Longest extrapolation beyond the last measurement. */
        const val MAX_AHEAD_MS = 250.0

        /** After a longer pause between measurements the trend is not trusted. */
        const val MAX_GAP_MS = 1_000.0
    }
}
