package app.ambisync.ui.area

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.core.color.ChannelPosition
import app.ambisync.core.color.ChannelRole
import app.ambisync.data.LampRoleStore
import app.ambisync.hue.HueStore
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import app.ambisync.sync.SyncController
import app.ambisync.tr
import app.ambisync.ui.scrollbar
import app.ambisync.ui.setup.AreaSketch
import app.ambisync.ui.setup.describePosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

fun ChannelRole.label(): String = when (this) {
    ChannelRole.Ambilight -> "Ambilight"
    ChannelRole.Room -> tr("Raumlicht", "Room light")
    ChannelRole.Off -> tr("Aus", "Off")
}

/**
 * Page of one entertainment area: use it, both sketch views, room light settings and the role of
 * each lamp (channel).
 * Focusing a lamp lets it light up briefly while AmbiSync is streaming.
 */
@Composable
fun AreaPage(area: app.ambisync.hue.EntertainmentArea, onBack: () -> Unit) {
    val context = LocalContext.current
    val hueStore = remember { HueStore(context) }
    val store = remember { LampRoleStore(context) }
    val areaId: String? = area.id
    val channels: List<ChannelPosition>? = area.channels
    var active by remember { mutableStateOf(hueStore.areaId == area.id) }
    var version by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf<Int?>(null) }
    var room by remember { mutableStateOf(store.room(area.id)) }
    val firstFocus = remember { FocusRequester() }
    // The OK that opened this page (or a long press of it) must not select the area right away.
    val openedAt = remember { System.currentTimeMillis() }
    val state by SyncController.state.collectAsState()

    BackHandler(onBack = onBack)
    // Show which lamp a channel is: while this area streams, it lights up white in the stream;
    // otherwise the lamp blinks via the bridge (after a short pause, so scrolling does not spam).
    var identifyChannel by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(identifyChannel) {
        val ch = identifyChannel ?: return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        if (SyncController.previewing.value == area.id) { SyncController.highlightChannel(ch); return@LaunchedEffect }
        val service = area.channelServices[ch] ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { hueStore.load()?.let { app.ambisync.hue.HueLights(it).identify(service) } }
        }
    }
    // Another area than the one in use: its lamps get a dim preview stream while this page is open,
    // so single channels (also segments of a gradient strip) can light up.
    androidx.compose.runtime.DisposableEffect(active) {
        if (!active) SyncController.setPreviewArea(area)
        onDispose { SyncController.setPreviewArea(null) }
    }
    val previewing by SyncController.previewing.collectAsState()
    fun streamed() = (active && state is app.ambisync.sync.LightState.Streaming) || previewing == area.id
    fun showLamp(ch: Int) {
        if (streamed()) SyncController.highlightChannel(ch) else identifyChannel = ch
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstFocus.requestFocus() }
    }

    fun changed() {
        version++
        SyncController.onLampConfigChanged()
    }

    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp)) {
        Text("‹  " + area.name, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(6.dp))
        Text(
            tr(
                "Ambilight: Lampe am TV, folgt ihrem Bildrand. Raumlicht: z. B. Deckenlampen – ruhige, gedimmte Grundstimmung des ganzen Bilds.",
                "Ambilight: lamp at the TV, follows its edge of the picture. Room light: e.g. ceiling lamps – calm, dimmed mood of the whole picture.",
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (area.withoutPositions) {
            Spacer(Modifier.height(4.dp))
            Text(
                tr(
                    "Alle Lampen stehen an derselben Stelle – dieser Bereich hat keine Positionen (z. B. von einer Musik-App angelegt). Für Ambilight die Lampen in der Hue-App platzieren.",
                    "All lamps are at the same spot – this area has no positions (e.g. created by a music app). For ambilight, place the lamps in the Hue app.",
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        // Selecting the area happens here: OK in the area list opens this page.
        ListItem(
            selected = false,
            onClick = {
                if (!active && System.currentTimeMillis() - openedAt > 1_000) {
                    hueStore.areaId = area.id
                    hueStore.areaName = area.name
                    active = true
                }
            },
            headlineContent = { Text(if (active) tr("✓ Wird verwendet", "✓ In use") else tr("Diesen Bereich verwenden", "Use this area")) },
            supportingContent = {
                Text(
                    if (active) tr("AmbiSync steuert diesen Bereich", "AmbiSync controls this area")
                    else tr("Vorschau: Lampen leuchten gedimmt, der Kanal im Fokus kurz hell", "Preview: lamps glow dimmed, the focused channel lights up briefly"),
                )
            },
            modifier = Modifier.focusRequester(firstFocus),
        )
        Spacer(Modifier.height(8.dp))
        val list = channels
        if (list == null) {
            Text(tr("Lade Lampen …", "Loading lamps …"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        version.let { }
        val roles = areaId?.let { store.roles(it, list) } ?: emptyMap()
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            AreaSketch(list, height = 110.dp, highlight = focused, roles = roles)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Stepper(tr("Raumlicht-Helligkeit", "Room light brightness"), "${(room.brightness * 100).roundToInt()} %") { d ->
                    room = room.copy(brightness = (room.brightness + d * 0.1f).coerceIn(0.1f, 1f))
                    store.setRoom(area.id, room)
                    changed()
                }
                Stepper(tr("Raumlicht-Ruhe", "Room light calmness"), String.format(java.util.Locale.getDefault(), "%.1f s", room.smoothingMs / 1000f)) { d ->
                    room = room.copy(smoothingMs = (room.smoothingMs + d * 500f).coerceIn(500f, 5_000f))
                    store.setRoom(area.id, room)
                    changed()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val listState = rememberLazyListState()
        LazyColumn(
            Modifier.scrollbar(listState, MaterialTheme.colorScheme.onSurfaceVariant).padding(end = 14.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(list, key = { it.id }) { ch ->
                val role = roles[ch.id] ?: ChannelRole.suggest(ch)
                Stepper(
                    title = tr("Kanal ${ch.id}", "Channel ${ch.id}") + " · " + describePosition(ch),
                    value = role.label(),
                    modifier = Modifier
                        .onFocusChanged {
                            if (it.isFocused) {
                                focused = ch.id
                                showLamp(ch.id)
                            }
                        },
                ) { d ->
                    val all = ChannelRole.entries
                    areaId?.let { store.setRole(it, ch.id, all[(all.indexOf(role) + d + all.size) % all.size]) }
                    changed()
                    if (streamed()) SyncController.highlightChannel(ch.id)
                }
            }
        }
    }
}

@Composable
private fun Stepper(title: String, value: String, modifier: Modifier = Modifier, onStep: (Int) -> Unit) {
    androidx.tv.material3.DenseListItem(
        selected = false,
        onClick = { onStep(+1) },
        headlineContent = { Text(title) },
        trailingContent = { Text("◀ $value ▶") },
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> { onStep(-1); true }
                Key.DirectionRight -> { onStep(+1); true }
                else -> false
            }
        },
    )
}
