package app.ambisync.core.color

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Maps channel positions to sampling regions of the visible picture.
 *
 * The horizontal screen position comes from x, the vertical one from z (height). A lamp is
 * assigned to the nearest screen edge and samples a strip of [ColorSettings.edgeDepth] along it.
 * Lamps near the centre (e.g. a lamp straight behind the TV) sample the whole picture.
 *
 * Positions are normalised per area: a gradient strip behind the TV typically spans only
 * x = ±0.6, but its outermost channels should still map to the picture edges.
 */
object ZoneMapper {
    private const val CENTER_RADIUS = 0.2

    fun regions(channels: List<ChannelPosition>, area: PixelRect, settings: ColorSettings): Map<Int, PixelRect> {
        val scaleX = scale(channels.maxOfOrNull { abs(it.x) })
        val scaleZ = scale(channels.maxOfOrNull { abs(it.z) })
        return channels.associate {
            it.id to region(it.copy(x = it.x * scaleX, z = it.z * scaleZ), area, settings)
        }
    }

    /** Stretch to ±1 unless the extent is tiny (all lamps in one line or point). */
    private fun scale(maxAbs: Double?): Double =
        if (maxAbs == null || maxAbs < 0.25) 1.0 else 1.0 / maxAbs.coerceAtMost(1.0)

    fun region(channel: ChannelPosition, area: PixelRect, settings: ColorSettings): PixelRect {
        val x = channel.x.coerceIn(-1.0, 1.0)
        val z = channel.z.coerceIn(-1.0, 1.0)
        if (area.isEmpty || (abs(x) < CENTER_RADIUS && abs(z) < CENTER_RADIUS)) return area

        // 0..1 within the picture; z = +1 is the top edge.
        val u = (x + 1) / 2
        val v = (1 - z) / 2
        val depthX = (area.width * settings.edgeDepth).roundToInt().coerceAtLeast(1)
        val depthY = (area.height * settings.edgeDepth).roundToInt().coerceAtLeast(1)

        return if (abs(x) >= abs(z)) {
            // Left or right edge, centred vertically at v.
            val span = (area.height * settings.regionSpan).roundToInt().coerceAtLeast(1)
            val cy = area.top + (v * area.height).roundToInt()
            val top = (cy - span / 2).coerceIn(area.top, area.bottom - span)
            val left = if (x < 0) area.left else area.right - depthX
            PixelRect(left, top, left + depthX, top + span)
        } else {
            // Top or bottom edge, centred horizontally at u.
            val span = (area.width * settings.regionSpan).roundToInt().coerceAtLeast(1)
            val cx = area.left + (u * area.width).roundToInt()
            val left = (cx - span / 2).coerceIn(area.left, area.right - span)
            val top = if (z > 0) area.top else area.bottom - depthY
            PixelRect(left, top, left + span, top + depthY)
        }
    }
}
