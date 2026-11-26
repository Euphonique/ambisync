package app.ambisync.core.color

import kotlin.math.exp

/**
 * Exponential smoothing towards the latest targets, advanced by the send loop at a fixed rate.
 * Works in sRGB space, which looks even to the eye for fades. Thread-safe.
 */
class ColorSmoother(@Volatile var timeConstantMs: Float = 100f) {
    private val targets = HashMap<Int, Rgb>()
    private val current = LinkedHashMap<Int, Rgb>()

    @Synchronized
    fun setTargets(colors: List<ChannelColor>) {
        colors.forEach { targets[it.channelId] = it.color }
    }

    /** Jump to the targets immediately (scene cut). */
    @Synchronized
    fun snap() {
        current.clear()
        current.putAll(targets)
    }

    @Synchronized
    fun step(dtMs: Float): List<ChannelColor> {
        val alpha = if (timeConstantMs <= 0f) 1f else (1 - exp(-dtMs / timeConstantMs)).coerceIn(0f, 1f)
        for ((id, target) in targets) {
            val c = current[id]
            current[id] = if (c == null) target else Rgb(
                c.r + (target.r - c.r) * alpha,
                c.g + (target.g - c.g) * alpha,
                c.b + (target.b - c.b) * alpha,
            )
        }
        return current.map { (id, rgb) -> ChannelColor(id, rgb) }
    }
}
