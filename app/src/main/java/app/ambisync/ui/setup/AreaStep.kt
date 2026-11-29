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
import androidx.compose.runtime.collectAsState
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
    /** [boxAreaName]: area the Sync Box streams to, if one is active and a box is paired. */
    data class Loaded(val areas: List<EntertainmentArea>, val boxAreaName: String? = null) : AreaUi
    data class Failed(val message: String) : AreaUi
}

/** Lists the bridge's entertainment areas as cards with a sketch of the lamp positions. */
@Composable
fun AreaStep(
    onSelectionChanged: (Boolean) -> Unit,
    /** Height of the area list; the wizard limits it, the devices page lets it fill the pane. */
    listModifier: Modifier = Modifier.heightIn(max = 250.dp),
    sketchHeight: androidx.compose.ui.unit.Dp = 60.dp,
    /** If set, OK opens the area (main menu) instead of selecting it right away (wizard). */
    onOpen: ((EntertainmentArea) -> Unit)? = null,
    /** Focus this area's card once loaded (e.g. when coming back from its page). */
    focusAreaId: String? = null,
) {
    val context = LocalContext.current
    val store = remember { HueStore(context) }
    var ui by remember { mutableStateOf<AreaUi>(AreaUi.Loading) }
    var selectedId by remember { mutableStateOf(store.areaId) }
    var reload by remember { mutableStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    val streamingAreaId by app.ambisync.sync.SyncController.streamingAreaId.collectAsState()
    val autoFocus = LocalAutoFocus.current

    LaunchedEffect(reload) {
        ui = AreaUi.Loading
        ui = withContext(Dispatchers.IO) {
            val bridge = store.load() ?: return@withContext AreaUi.Failed(tr("Keine Bridge gekoppelt – bitte einen Schritt zurück.", "No bridge paired – please go back one step."))
            runCatching {
                val areas = bridge.client().entertainmentAreas(bridge.appKey)
                val box = if (areas.any { it.status == "active" }) app.ambisync.syncbox.SyncBoxStore(context).load() else null
                val boxArea = box?.let { b ->
                    runCatching { if (b.client().execution().syncActive) b.client().hueAreaName() else null }.getOrNull()
                }
                AreaUi.Loaded(areas, boxArea)
            }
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
            if (autoFocus || focusAreaId != null) runCatching { firstFocus.requestFocus() }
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
            val focusIndex = s.areas.indexOfFirst { it.id == (focusAreaId ?: selectedId) }.coerceAtLeast(0)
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
                        streamer = streamerLabel(area, s.boxAreaName, streamingAreaId),
                        sketchHeight = sketchHeight,
                        area = area,
                        selected = area.id == selectedId,
                        onClick = {
                            if (onOpen != null) {
                                onOpen(area)
                            } else {
                                selectedId = area.id
                                store.areaId = area.id
                                store.areaName = area.name
                                onSelectionChanged(true)
                            }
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
private fun AreaCard(streamer: String?, area: EntertainmentArea, selected: Boolean, onClick: () -> Unit, modifier: Modifier, sketchHeight: androidx.compose.ui.unit.Dp) {
    val accent = MaterialTheme.colorScheme.primary
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        border = if (selected) CardDefaults.border(border = Border(androidx.compose.foundation.BorderStroke(2.dp, accent))) else CardDefaults.border(),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        // No grey card background (used nowhere else in the app); focus shows as border and scale.
        colors = CardDefaults.colors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
            focusedContentColor = MaterialTheme.colorScheme.onSurface,
            pressedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
            pressedContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AreaSketch(area.channels, height = sketchHeight)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(area.name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    countText(area.lightCount, area.channels.size) + (streamer?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (selected) Text("✓", color = accent, style = MaterialTheme.typography.titleLarge)
        }
    }
}


/** Who streams to [area] right now: AmbiSync, the Sync Box, or another app (null = nobody). */
private fun streamerLabel(area: EntertainmentArea, boxAreaName: String?, streamingAreaId: String?): String? = when {
    area.id == streamingAreaId -> tr("AmbiSync aktiv", "AmbiSync active")
    area.status != "active" -> null
    boxAreaName != null && boxAreaName == area.name -> tr("Sync Box aktiv", "Sync Box active")
    else -> tr("Sync aktiv", "Sync active")
}

/** "1 Lampe · 7 Kanäle" with correct singular/plural in both languages. */
private fun countText(lights: Int, channels: Int): String {
    val l = if (lights == 1) tr("1 Lampe", "1 light") else tr("$lights Lampen", "$lights lights")
    val c = if (channels == 1) tr("1 Kanal", "1 channel") else tr("$channels Kanäle", "$channels channels")
    return "$l · $c"
}
