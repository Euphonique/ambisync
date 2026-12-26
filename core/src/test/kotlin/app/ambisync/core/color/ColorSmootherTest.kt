package app.ambisync.core.color

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorSmootherTest {
    /** Simulated time: measurements and the 50 Hz send loop run on this clock. */
    private class Clock {
        var ms = 0.0
    }

    private fun grey(v: Float) = listOf(ChannelColor(1, Rgb(v, v, v)))

    private fun ColorSmoother.runFor(clock: Clock, ms: Int, onStep: (Float) -> Unit = {}): Float {
        var last = 0f
        repeat(ms / 20) {
            clock.ms += 20
            last = step(20f).single().color.r
            onStep(last)
        }
        return last
    }

    @Test
    fun `step response starts at once, settles without overshoot`() {
        val clock = Clock()
        val s = ColorSmoother(200f) { clock.ms }
        s.setTargets(grey(0f))
        s.runFor(clock, 100)
        s.setTargets(grey(0.2f)) // below the cut threshold: a normal change
        val values = ArrayList<Float>()
        s.runFor(clock, 1_000) { values += it }
        assertTrue(values[1] > 0.001f, "moves right away")
        assertTrue(values.zipWithNext().all { (a, b) -> b >= a - 1e-6f }, "monotonic")
        assertTrue(values.all { it <= 0.2f + 1e-4f }, "no overshoot")
        assertEquals(0.2f, values.last(), 0.005f)
    }

    @Test
    fun `prediction follows a ramp between sparse measurements`() {
        // A slow fade measured only 5 times per second (every 200 ms).
        fun error(predict: Boolean): Float {
            val clock = Clock()
            val s = ColorSmoother(100f) { clock.ms }.also { it.predict = predict }
            var truth = 0.1f
            var sum = 0f
            var n = 0
            repeat(25) { i ->
                s.setTargets(grey(truth))
                repeat(10) {
                    clock.ms += 20
                    truth += 0.0006f // a steady fade: 0.03 per second
                    val out = s.step(20f).single().color.r
                    if (i > 5) { sum += abs(out - truth); n++ }
                }
            }
            return sum / n
        }
        val with = error(true)
        val without = error(false)
        assertTrue(with < without * 0.6f, "prediction lags less: $with vs $without")
    }

    @Test
    fun `a cut resets the trend and never overshoots`() {
        val clock = Clock()
        val s = ColorSmoother(100f) { clock.ms }
        // Rising trend, then a hard cut down to black.
        var v = 0.3f
        repeat(10) {
            s.setTargets(grey(v)); v += 0.02f
            s.runFor(clock, 200)
        }
        s.setTargets(grey(0f))
        val after = ArrayList<Float>()
        s.runFor(clock, 1_000) { after += it }
        assertTrue(after.all { it >= -1e-6f }, "stays in range")
        assertEquals(0f, after.last(), 0.01f)
    }

    @Test
    fun `prediction stays within the colour range and stops extrapolating`() {
        val clock = Clock()
        val s = ColorSmoother(50f) { clock.ms }
        var v = 0.85f
        repeat(6) {
            s.setTargets(grey(v)); v += 0.03f
            s.runFor(clock, 200)
        }
        // No more measurements: the output must not keep running away.
        val later = s.runFor(clock, 3_000)
        assertTrue(later <= 1f, "clamped: $later")
        val evenLater = s.runFor(clock, 1_000)
        assertEquals(later, evenLater, 0.001f)
    }

    @Test
    fun `snap jumps to the measurement`() {
        val clock = Clock()
        val s = ColorSmoother(500f) { clock.ms }
        s.setTargets(grey(0f))
        s.runFor(clock, 100)
        s.setTargets(grey(0.9f))
        s.snap()
        clock.ms += 20
        assertEquals(0.9f, s.step(20f).single().color.r, 0.001f)
    }

    @Test
    fun `channels with their own time constant keep fading on snap`() {
        val clock = Clock()
        val s = ColorSmoother(100f) { clock.ms }
        s.perChannelMs = mapOf(2 to 1_500f)
        s.setTargets(listOf(ChannelColor(1, Rgb(0f, 0f, 0f)), ChannelColor(2, Rgb(0f, 0f, 0f))))
        s.runFor2(clock)
        s.setTargets(listOf(ChannelColor(1, Rgb(1f, 1f, 1f)), ChannelColor(2, Rgb(1f, 1f, 1f))))
        s.snap()
        clock.ms += 20
        val out = s.step(20f).associate { it.channelId to it.color.r }
        assertEquals(1f, out.getValue(1), 0.001f)
        assertTrue(out.getValue(2) < 0.1f, "room light still fading")
    }

    private fun ColorSmoother.runFor2(clock: Clock) {
        repeat(5) { clock.ms += 20; step(20f) }
    }
}
