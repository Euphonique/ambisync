package app.ambisync.ui.status

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.capture.CaptureEngine
import app.ambisync.capture.CaptureState
import app.ambisync.core.capture.Frame
import app.ambisync.service.SyncService
import app.ambisync.sync.LightState
import app.ambisync.sync.SyncPipeline
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import java.nio.ByteBuffer
import java.util.Locale

@Composable
fun StatusScreen() {
    val context = LocalContext.current
    val state by CaptureEngine.state.collectAsState()
    val preview by CaptureEngine.preview.collectAsState()
    val log by CaptureEngine.log.collectAsState()
    val light by SyncPipeline.state.collectAsState()
    val colors by SyncPipeline.colors.collectAsState()
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { primaryFocus.requestFocus() }

    Row(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 58.dp, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(40.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Status", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(16.dp))
            Text(
                describe(state),
                style = MaterialTheme.typography.titleMedium,
                color = if (state is CaptureState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            hint(state)?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                describe(light),
                style = MaterialTheme.typography.titleMedium,
                color = if (light is LightState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state == CaptureState.Idle) {
                    Button(onClick = { SyncService.start(context) }, modifier = Modifier.focusRequester(primaryFocus)) {
                        Text("Aufnahme starten")
                    }
                } else {
                    OutlinedButton(onClick = { SyncService.stop(context) }, modifier = Modifier.focusRequester(primaryFocus)) {
                        Text("Aufnahme stoppen")
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Protokoll", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            Column {
                log.takeLast(10).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }

        Column(Modifier.width(480.dp)) {
            Text("Vorschau", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                val frame = preview
                if (frame != null && state is CaptureState.Running) {
                    val bitmap = remember(frame) { frame.toBitmap().asImageBitmap() }
                    Image(
                        bitmap = bitmap,
                        contentDescription = "Aufgenommenes Bild",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("Keine Aufnahme", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (colors.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Lampen", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    colors.forEach { c ->
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(c.color.r, c.color.g, c.color.b))
                                .border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp)),
                        )
                    }
                }
            }
        }
    }
}

private fun Frame.toBitmap(): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        // ARGB_8888 bitmaps store pixels as RGBA bytes in memory, matching the helper format.
        copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
    }

private fun describe(state: CaptureState): String = when (state) {
    CaptureState.Idle -> "Aufnahme aus"
    CaptureState.Connecting -> "Verbinde mit ADB …"
    CaptureState.StartingHelper -> "Starte Bildaufnahme …"
    is CaptureState.Running -> if (state.fps < 0.5f) {
        "Aufnahme läuft · ${state.width}×${state.height} · Bild unverändert"
    } else {
        String.format(Locale.GERMANY, "Aufnahme läuft · %d×%d · %.0f fps", state.width, state.height, state.fps)
    }
    is CaptureState.Error -> "Fehler – neuer Versuch in ${state.retryInMs / 1000} s"
}

private fun describe(state: LightState): String = when (state) {
    LightState.Off -> "Lampen aus"
    LightState.NotConfigured -> "Lampen: Bridge oder Bereich nicht eingerichtet"
    LightState.Starting -> "Verbinde mit Hue Bridge …"
    is LightState.Streaming -> "Lampen: synchronisiert · ${state.areaName} · ${state.channels} Kanäle"
    is LightState.Error -> "Lampen: ${state.message}"
}

private fun hint(state: CaptureState): String? = when (state) {
    CaptureState.Connecting -> "Falls am Fernseher eine Debugging-Abfrage erscheint: „Immer zulassen“ wählen."
    is CaptureState.Error -> when (state.reason) {
        CaptureState.Reason.AdbDisabled ->
            "Netzwerk-Debugging ist aus. Aktivieren unter Einstellungen → System → Entwickleroptionen."
        CaptureState.Reason.AdbUnauthorized ->
            "Die Debugging-Abfrage wurde abgelehnt. Beim nächsten Versuch „Immer zulassen“ wählen."
        else -> state.message
    }
    else -> null
}
