package app.ambisync.ui.setup

import app.ambisync.tr
import app.ambisync.ui.scrollbar
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.hue.EntertainmentArea
import app.ambisync.hue.HueStore
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface AreaUi {
    data object Loading : AreaUi
    data class Loaded(val areas: List<EntertainmentArea>) : AreaUi
    data class Failed(val message: String) : AreaUi
}

/** Lists the bridge's entertainment areas as cards with a sketch of the lamp positions. */
@Composable
fun AreaStep(
    onSelectionChanged: (Boolean) -> Unit,
    /** Height of the area list; the wizard limits it, the devices page lets it fill the pane. */
    listModifier: Modifier = Modifier.heightIn(max = 250.dp),
) {
    val context = LocalContext.current
    val store = remember { HueStore(context) }
    var ui by remember { mutableStateOf<AreaUi>(AreaUi.Loading) }
    var selectedId by remember { mutableStateOf(store.areaId) }
    var reload by remember { mutableStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current

    LaunchedEffect(reload) {
        ui = AreaUi.Loading
        ui = withContext(Dispatchers.IO) {
            val bridge = store.load() ?: return@withContext AreaUi.Failed(tr("Keine Bridge gekoppelt – bitte einen Schritt zurück.", "No bridge paired – please go back one step."))
            runCatching { AreaUi.Loaded(bridge.client().entertainmentAreas(bridge.appKey)) }
                .getOrElse { AreaUi.Failed(tr("Bereiche konnten nicht geladen werden: ${it.message}", "Areas could not be loaded: ${it.message}")) }
        }
        val loaded = ui as? AreaUi.Loaded
        if (loaded != null && loaded.areas.none { it.id == selectedId }) selectedId = null
        if (loaded != null && selectedId == null && loaded.areas.size == 1) {
            selectedId = loaded.areas.single().id
            store.areaId = loaded.areas.single().id
            store.areaName = loaded.areas.single().name
        }
        onSelectionChanged(selectedId != null)
    }
    // Focus once the cards are actually composed (a frame after loading finished).
    LaunchedEffect(ui) {
        if (ui !is AreaUi.Loading) {
            withFrameNanos { }
            if (autoFocus) runCatching { firstFocus.requestFocus() }
        }
    }

    when (val s = ui) {
        AreaUi.Loading -> Text(tr("Lade Entertainment-Bereiche …", "Loading entertainment areas …"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        is AreaUi.Failed -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.widthIn(max = 640.dp))
            Button(onClick = { reload++ }, modifier = Modifier.focusRequester(firstFocus)) { Text(tr("Erneut laden", "Reload")) }
        }
        is AreaUi.Loaded -> if (s.areas.isEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    tr("Auf der Bridge gibt es noch keinen Entertainment-Bereich. Lege in der Hue-App unter ", "There is no entertainment area on the bridge yet. Create one in the Hue app under ") +
                        tr("Einstellungen → Entertainment-Bereiche einen an und lade dann neu.", "Settings → Entertainment areas and reload."),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.widthIn(max = 640.dp),
                )
                Button(onClick = { reload++ }, modifier = Modifier.focusRequester(firstFocus)) { Text(tr("Erneut laden", "Reload")) }
            }
        } else {
            // Focus the current selection (or the first card), never silently another area.
            val focusIndex = s.areas.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = focusIndex)
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = listModifier.widthIn(max = 654.dp)
                    .scrollbar(listState, MaterialTheme.colorScheme.onSurfaceVariant)
                    .padding(end = 14.dp),
            ) {
                itemsIndexed(s.areas) { i, area ->
                    AreaCard(
                        area = area,
                        selected = area.id == selectedId,
                        onClick = {
                            selectedId = area.id
                            store.areaId = area.id
                            store.areaName = area.name
                            onSelectionChanged(true)
                        },
                        modifier = if (i == focusIndex) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }
    }
}

/** One area as a full-width row: lamp sketch on the left, name and details next to it. */
@Composable
private fun AreaCard(area: EntertainmentArea, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        border = if (selected) CardDefaults.border(border = Border(androidx.compose.foundation.BorderStroke(2.dp, accent))) else CardDefaults.border(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PositionSketch(area, accent)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(area.name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    countText(area.lightCount, area.channels.size) + if (area.status == "active") tr(" · in Benutzung", " · in use") else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (selected) Text("✓", color = accent, style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** Front view: the screen as a rectangle, channels as dots at (x, z). */
@Composable
private fun PositionSketch(area: EntertainmentArea, accent: Color) {
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(144.dp, 81.dp)) {
        val tvW = size.width * 0.6f
        val tvH = size.height * 0.6f
        drawRect(
            outline,
            topLeft = Offset((size.width - tvW) / 2, (size.height - tvH) / 2),
            size = Size(tvW, tvH),
            style = Stroke(width = 2f),
        )
        area.channels.forEach { ch ->
            val x = ((ch.x.coerceIn(-1.0, 1.0) + 1) / 2 * size.width).toFloat()
            val y = ((1 - ch.z.coerceIn(-1.0, 1.0)) / 2 * size.height).toFloat()
            drawCircle(accent, radius = 6f, center = Offset(x, y))
        }
    }
}

/** "1 Lampe · 7 Kanäle" with correct singular/plural in both languages. */
private fun countText(lights: Int, channels: Int): String {
    val l = if (lights == 1) tr("1 Lampe", "1 light") else tr("$lights Lampen", "$lights lights")
    val c = if (channels == 1) tr("1 Kanal", "1 channel") else tr("$channels Kanäle", "$channels channels")
    return "$l · $c"
}
