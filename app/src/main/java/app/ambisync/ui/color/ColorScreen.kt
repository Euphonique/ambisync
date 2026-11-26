package app.ambisync.ui.color

import androidx.compose.foundation.background
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import app.ambisync.core.color.ColorSettings
import app.ambisync.data.ColorStore
import app.ambisync.sync.SyncController
import java.util.Locale
import kotlin.math.roundToInt

/** One adjustable value; left/right on the remote change it in [step]s. */
private class Setting(
    val title: String,
    val description: String,
    val min: Float,
    val max: Float,
    val step: Float,
    val get: (ColorSettings) -> Float,
    val set: (ColorSettings, Float) -> ColorSettings,
    val format: (Float) -> String,
)

private fun percent(v: Float) = "${(v * 100).roundToInt()} %"

private val settingsList = listOf(
    Setting("Helligkeit", "Gesamthelligkeit der Lampen", 0.1f, 1f, 0.05f, { it.brightness }, { s, v -> s.copy(brightness = v) }, ::percent),
    Setting(
        "Sättigung", "Mehr Sättigung gleicht das blasse Bild von HDR-Inhalten aus (100 % = unverändert)",
        0.5f, 2f, 0.05f, { it.saturation }, { s, v -> s.copy(saturation = v) }, ::percent,
    ),
    Setting(
        "Glättung", "Wie weich die Lampen Farbwechseln folgen (0 = sofort)",
        0f, 600f, 20f, { it.smoothingMs }, { s, v -> s.copy(smoothingMs = v) }, { "${it.roundToInt()} ms" },
    ),
    Setting(
        "Mindesthelligkeit", "Lampen gehen bei dunklen Szenen nicht ganz aus",
        0f, 0.3f, 0.01f, { it.minBrightness }, { s, v -> s.copy(minBrightness = v) }, ::percent,
    ),
    Setting(
        "Kontrast (Gamma)", "Höher = dunkle Töne dunkler, Licht ruhiger; 1,0 = neutral",
        0.6f, 2.2f, 0.1f, { it.gamma }, { s, v -> s.copy(gamma = v) }, { String.format(Locale.GERMANY, "%.1f", it) },
    ),
    Setting(
        "Bildrand je Lampe", "Wie weit eine Lampe vom Rand ins Bild schaut",
        0.05f, 0.4f, 0.05f, { it.edgeDepth }, { s, v -> s.copy(edgeDepth = v) }, ::percent,
    ),
)

@Composable
fun ColorScreen() {
    val context = LocalContext.current
    val store = remember { ColorStore(context) }
    var settings by remember { mutableStateOf(store.load()) }
    val colors by SyncController.colors.collectAsState()
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }

    fun update(new: ColorSettings) {
        settings = new
        store.save(new)
        SyncController.settings = new // applies live to a running sync
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text("Farbe", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            "Mit ◀ ▶ auf der Fernbedienung einstellen. Läuft der Sync, siehst du die Wirkung sofort.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(settingsList, key = { it.title }) { item ->
                    SettingRow(
                        item = item,
                        value = item.get(settings),
                        onChange = { update(item.set(settings, it)) },
                        modifier = if (item === settingsList.first()) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
                item(key = "reset") {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { store.reset(); update(ColorSettings()) }) { Text("Standardwerte") }
                }
            }
            Column(Modifier.width(140.dp)) {
                Text("Lampen jetzt", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                if (colors.isEmpty()) {
                    Text("Sync läuft gerade nicht", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    colors.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { c ->
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(c.color.r, c.color.g, c.color.b)),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingRow(item: Setting, value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    fun stepBy(dir: Int) {
        val next = (value + dir * item.step).coerceIn(item.min, item.max)
        // Round to the step grid to avoid float drift.
        onChange(((next - item.min) / item.step).roundToInt() * item.step + item.min)
    }
    ListItem(
        selected = false,
        onClick = { stepBy(+1) },
        headlineContent = { Text(item.title) },
        supportingContent = { Text(item.description) },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text("◀ ${item.format(value)} ▶")
                Spacer(Modifier.height(6.dp))
                ValueBar((value - item.min) / (item.max - item.min))
            }
        },
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> { stepBy(-1); true }
                Key.DirectionRight -> { stepBy(+1); true }
                else -> false
            }
        },
    )
}

@Composable
private fun ValueBar(fraction: Float) {
    Box(
        Modifier
            .width(120.dp)
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
