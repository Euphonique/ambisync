package app.ambisync.core.color

import kotlin.math.exp

/**
 * Exponential smoothing towards the latest targets, advanced by the send loop at a fixed rate.
 * Works in sRGB space, which looks even to the eye for fades. Thread-safe.
 */
class ColorSmoother(@Volatile var timeConstantMs: Float = 100f) {
    /** Channels with their own (usually slower) time constant, e.g. room lights. */
    @Volatile var perChannelMs: Map<Int, Float> = emptyMap()

    private val targets = HashMap<Int, Rgb>()
    private val current = LinkedHashMap<Int, Rgb>()

    @Synchronized
    fun setTargets(colors: List<ChannelColor>) {
        colors.forEach { targets[it.channelId] = it.color }
    }

    /** Jump to the targets immediately (scene cut). Channels with their own time constant keep fading. */
    @Synchronized
    fun snap() {
        val own = perChannelMs
        for ((id, target) in targets) if (id !in own) current[id] = target
    }

    @Synchronized
    fun step(dtMs: Float): List<ChannelColor> {
        val own = perChannelMs
        val defaultAlpha = alphaFor(timeConstantMs, dtMs)
        for ((id, target) in targets) {
            val alpha = own[id]?.let { alphaFor(it, dtMs) } ?: defaultAlpha
            val c = current[id]
            current[id] = if (c == null) target else Rgb(
                c.r + (target.r - c.r) * alpha,
                c.g + (target.g - c.g) * alpha,
                c.b + (target.b - c.b) * alpha,
            )
        }
        return current.map { (id, rgb) -> ChannelColor(id, rgb) }
    }

    private fun alphaFor(timeConstantMs: Float, dtMs: Float): Float =
        if (timeConstantMs <= 0f) 1f else (1 - exp(-dtMs / timeConstantMs)).coerceIn(0f, 1f)
}
