package app.ambisync.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Thin vertical scroll indicator at the right edge of a LazyColumn, only when the list is longer
 * than the visible area. Combine with some end padding inside, e.g.
 * `Modifier.scrollbar(state, color).padding(end = 12.dp)`, so items do not cover the bar.
 */
fun Modifier.scrollbar(state: LazyListState, color: Color): Modifier = drawWithContent {
    drawContent()
    val info = state.layoutInfo
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo
    if (total == 0 || visible.isEmpty()) return@drawWithContent
    val first = visible.first()
    val visibleCount = visible.size - if (visible.last().offset + visible.last().size > info.viewportEndOffset) 0.5f else 0f
    if (visibleCount >= total && first.index == 0 && first.offset >= 0) return@drawWithContent

    // Position in "items", including the partially scrolled first item.
    val firstFraction = if (first.size > 0) (-first.offset).toFloat() / first.size else 0f
    val start = ((first.index + firstFraction) / total).coerceIn(0f, 1f)
    val extent = (visibleCount / total).coerceIn(0.08f, 1f)

    val width = 4.dp.toPx()
    val trackHeight = size.height
    val barHeight = extent * trackHeight
    val y = (start * trackHeight).coerceAtMost(trackHeight - barHeight)
    val x = size.width - width
    drawRoundRect(color.copy(alpha = 0.15f), Offset(x, 0f), Size(width, trackHeight), CornerRadius(width / 2))
    drawRoundRect(color.copy(alpha = 0.6f), Offset(x, y), Size(width, barHeight), CornerRadius(width / 2))
}
