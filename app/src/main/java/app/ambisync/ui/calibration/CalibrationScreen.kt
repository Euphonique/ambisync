package app.ambisync.ui.calibration

import app.ambisync.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.core.color.ChannelGains
import app.ambisync.core.color.ChannelPosition
import app.ambisync.data.CalibrationStore
import app.ambisync.hue.HueStore
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import app.ambisync.sync.SyncController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TestColor(val name: String, val color: Color)

private val testColors = listOf(
    TestColor(tr("Weiß", "White"), Color.White),
    TestColor(tr("Rot", "Red"), Color(1f, 0f, 0f)),
    TestColor(tr("Grün", "Green"), Color(0f, 1f, 0f)),
    TestColor(tr("Blau", "Blue"), Color(0f, 0f, 1f)),
)

/**
 * Full-screen white balance calibration. The screen shows a test colour, AmbiSync captures it
 * like any other picture and the lamps show it too; the user adjusts R/G/B per lamp until the
 * lamps match the screen. The control panel stays in the middle, away from the sampled edges.
 */
@Composable
fun CalibrationScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val hueStore = remember { HueStore(context) }
    val store = remember { CalibrationStore(context) }
    val areaId = remember { hueStore.areaId }
    var channels by remember { mutableStateOf<List<ChannelPosition>>(emptyList()) }
    var gains by remember { mutableStateOf(areaId?.let { store.load(it) } ?: emptyMap()) }
    var colorIndex by remember { mutableIntStateOf(0) }
    /** -1 = all lamps. */
    var channelIndex by remember { mutableIntStateOf(-1) }
    val firstFocus = remember { FocusRequester() }

    DisposableEffect(Unit) {
        SyncController.setCalibrating(context, true)
        onDispose { SyncController.setCalibrating(context, false) }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { firstFocus.requestFocus() }
        channels = withContext(Dispatchers.IO) {
            val bridge = hueStore.load() ?: return@withContext emptyList()
            runCatching { bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId }?.channels }
                .getOrNull().orEmpty()
        }
    }
    BackHandler(onBack = onClose)

    val selectedIds = if (channelIndex < 0) channels.map { it.id } else listOfNotNull(channels.getOrNull(channelIndex)?.id)
    val shown = selectedIds.firstOrNull()?.let { gains[it] } ?: ChannelGains.NEUTRAL

    fun setGain(update: (ChannelGains) -> ChannelGains) {
        val id = areaId ?: return
        val next = gains.toMutableMap()
        selectedIds.forEach { ch ->
            val g = update(next[ch] ?: ChannelGains.NEUTRAL)
            next[ch] = g
            store.save(id, ch, g)
        }
        gains = next
        SyncController.gains = next
    }

    Box(Modifier.fillMaxSize().background(testColors[colorIndex].color), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(400.dp)
                // Compact on purpose: the lamps sample the outer 15 % of each edge, the panel stays clear of it.
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(tr("Kalibrierung", "Calibration"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                tr("Rot/Grün/Blau regeln, bis die Lampen zum Bild passen.", "Adjust red/green/blue until the lamps match the screen."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Stepper(tr("Testfarbe", "Test colour"), testColors[colorIndex].name, Modifier.focusRequester(firstFocus)) {
                colorIndex = (colorIndex + it + testColors.size) % testColors.size
            }
            Stepper(tr("Lampe", "Lamp"), if (channelIndex < 0) tr("Alle", "All") else describe(channels[channelIndex])) {
                channelIndex = (channelIndex + it).coerceIn(-1, channels.lastIndex)
            }
            Stepper(tr("Rot", "Red"), percent(shown.r)) { d -> setGain { it.copy(r = step(it.r, d)) } }
            Stepper(tr("Grün", "Green"), percent(shown.g)) { d -> setGain { it.copy(g = step(it.g, d)) } }
            Stepper(tr("Blau", "Blue"), percent(shown.b)) { d -> setGain { it.copy(b = step(it.b, d)) } }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = { setGain { ChannelGains.NEUTRAL } }) {
                Text(if (channelIndex < 0) tr("Alle zurücksetzen", "Reset all") else tr("Lampe zurücksetzen", "Reset lamp"))
            }
            Text(tr("◀ ▶ ändern · Zurück beendet", "◀ ▶ change · Back exits"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

private fun step(v: Float, dir: Int) = ((v + dir * 0.05f) * 20).roundToInt().div(20f).coerceIn(0.3f, 1f)

private fun percent(v: Float) = "${(v * 100).roundToInt()} %"

/** "Kanal 3 · oben links" from the channel position. */
private fun describe(ch: ChannelPosition): String {
    val h = when {
        ch.x < -0.15 -> tr("links", "left")
        ch.x > 0.15 -> tr("rechts", "right")
        else -> tr("Mitte", "centre")
    }
    val v = when {
        ch.z > 0.15 -> tr("oben", "top")
        ch.z < -0.15 -> tr("unten", "bottom")
        else -> if (abs(ch.x) > 0.15) tr("mittig", "middle") else ""
    }
    return "Kanal ${ch.id} · ${listOf(v, h).filter { it.isNotEmpty() }.joinToString(" ")}"
}
