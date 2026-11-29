package app.ambisync.ui.setup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.core.color.ChannelPosition
import app.ambisync.core.color.ChannelRole
import app.ambisync.tr

/**
 * Two small views of an entertainment area, because one 2D view cannot show Hue's 3D positions:
 * - room from above (like the Hue app): TV as a bar at the top, lamps at x/y; ceiling lamps as rings,
 * - TV wall from the front: which lamp gets which edge of the picture (x/z).
 * [highlight] marks one channel, [roles] dims room lights and crosses out switched-off ones.
 */
@Composable
fun AreaSketch(
    channels: List<ChannelPosition>,
    height: Dp,
    highlight: Int? = null,
    roles: Map<Int, ChannelRole> = emptyMap(),
    labels: Boolean = true,
) {
    val accent = MaterialTheme.colorScheme.primary
    val room = MaterialTheme.colorScheme.secondary
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    val strong = MaterialTheme.colorScheme.onSurface

    fun colorOf(id: Int) = when {
        id == highlight -> strong
        roles[id] == ChannelRole.Room -> room
        roles[id] == ChannelRole.Off -> outline.copy(alpha = 0.4f)
        else -> accent
    }

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(height, height)) {
                // Room outline and TV bar at the top (TV wall = y +1 in Hue coordinates).
                drawRoundRect(outline.copy(alpha = 0.5f), style = Stroke(1.5f), cornerRadius = CornerRadius(6f))
                drawRect(outline, topLeft = Offset(size.width * 0.25f, 2f), size = Size(size.width * 0.5f, size.height * 0.05f))
                spread(channels, { it.x }, { it.y }).forEach { (ch, dx, dy) ->
                    val x = ((ch.x.coerceIn(-1.0, 1.0) + 1) / 2 * size.width).toFloat() + dx
                    val y = ((1 - ch.y.coerceIn(-1.0, 1.0)) / 2 * size.height).toFloat() + dy
                    val r = if (ch.id == highlight) 8f else 6f
                    if (ch.z > 0.5) {
                        drawCircle(colorOf(ch.id), radius = r + 1f, center = Offset(x, y), style = Stroke(2.5f)) // ceiling
                    } else {
                        drawCircle(colorOf(ch.id), radius = r, center = Offset(x, y))
                    }
                }
            }
            if (labels) SketchLabel(tr("Raum von oben", "Room from above"))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(height * 16f / 9f, height)) {
                val tvW = size.width * 0.6f
                val tvH = size.height * 0.6f
                drawRect(outline, topLeft = Offset((size.width - tvW) / 2, (size.height - tvH) / 2), size = Size(tvW, tvH), style = Stroke(2f))
                spread(channels, { it.x }, { it.z }).forEach { (ch, dx, dy) ->
                    val x = ((ch.x.coerceIn(-1.0, 1.0) + 1) / 2 * size.width).toFloat() + dx
                    val y = ((1 - ch.z.coerceIn(-1.0, 1.0)) / 2 * size.height).toFloat() + dy
                    drawCircle(colorOf(ch.id), radius = if (ch.id == highlight) 8f else 6f, center = Offset(x, y))
                }
            }
            if (labels) SketchLabel(tr("TV-Wand", "TV wall"))
        }
    }
}

@Composable
private fun SketchLabel(text: String) {
    Spacer(Modifier.height(2.dp))
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Readable description of a channel position, e.g. "Decke · links" or "unten rechts". */
fun describePosition(ch: ChannelPosition): String {
    val h = when {
        ch.x < -0.2 -> tr("links", "left")
        ch.x > 0.2 -> tr("rechts", "right")
        else -> tr("Mitte", "centre")
    }
    val v = when {
        ch.z > 0.5 -> tr("Decke", "ceiling")
        ch.z < -0.3 -> tr("unten", "bottom")
        ch.z > 0.2 -> tr("oben", "top")
        else -> ""
    }
    val depth = if (ch.y < 0.3) tr("im Raum", "in the room") else tr("am TV", "at the TV")
    return listOf(v, h, depth).filter { it.isNotEmpty() }.joinToString(" · ")
}

/**
 * Channels at (nearly) the same position would be drawn exactly on top of each other (e.g. apps
 * that put all channels in the room centre). Such groups are arranged in a small circle, so the
 * number of lamps stays visible. Returns channel with pixel offset.
 */
private fun spread(
    channels: List<ChannelPosition>,
    a: (ChannelPosition) -> Double,
    b: (ChannelPosition) -> Double,
): List<Triple<ChannelPosition, Float, Float>> =
    channels.groupBy { Math.round(a(it) * 20) to Math.round(b(it) * 20) }.values.flatMap { group ->
        if (group.size == 1) {
            listOf(Triple(group.single(), 0f, 0f))
        } else {
            val radius = 6f + group.size * 1.5f
            group.mapIndexed { i, ch ->
                val angle = 2 * Math.PI * i / group.size
                Triple(ch, (radius * Math.cos(angle)).toFloat(), (radius * Math.sin(angle)).toFloat())
            }
        }
    }
