package app.ambisync.ui.status

import android.graphics.Bitmap
import app.ambisync.ui.LocalAutoFocus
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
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
import app.ambisync.data.AppPrefs
import app.ambisync.ui.color.label
import app.ambisync.sync.LightState
import app.ambisync.sync.SyncController
import app.ambisync.core.orchestrator.Override
import app.ambisync.core.orchestrator.Source
import app.ambisync.core.orchestrator.Playback
import app.ambisync.ui.behavior.label
import app.ambisync.ui.behavior.title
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
    val light by SyncController.state.collectAsState()
    val colors by SyncController.colors.collectAsState()
    val source by SyncController.source.collectAsState()
    val override by SyncController.override.collectAsState()
    val playback by SyncController.playback.collectAsState()
    val profile by SyncController.profile.collectAsState()
    val hdr by SyncController.hdr.collectAsState()
    val primaryFocus = remember { FocusRequester() }
    // Re-focus when the button set changes (start button <-> override buttons).
    val autoFocus = LocalAutoFocus.current
    // Start/stop swaps the buttons; keep the focus on the new primary button instead of losing it.
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(light == LightState.Off) {
        withFrameNanos { }
        if (autoFocus || refocus) runCatching { primaryFocus.requestFocus() }
        refocus = false
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Status", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(16.dp))
            Text(
                describe(light),
                style = MaterialTheme.typography.titleMedium,
                color = if (light is LightState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Quelle: " + describe(source, context) +
                    if (playback != Playback.Unknown) " · ${playback.label()}" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (light is LightState.Streaming) {
                Text(
                    "Farbprofil: ${profile.label()}" + when (hdr) {
                        app.ambisync.core.color.HdrMode.Hdr10 -> " (HDR10 / Dolby Vision erkannt)"
                        app.ambisync.core.color.HdrMode.Hlg -> " (HLG erkannt)"
                        app.ambisync.core.color.HdrMode.Sdr -> ""
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "Aufnahme: " + describe(state),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state is CaptureState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            hint(state)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
            if (light == LightState.Off) {
                Button(onClick = { refocus = true; SyncService.start(context) }, modifier = Modifier.focusRequester(primaryFocus)) {
                    Text("Lichtsync starten")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(Override.Auto to "Automatisch", Override.AlwaysOn to "Immer an", Override.Off to "Aus").forEachIndexed { i, (value, label) ->
                        val mod = if (i == 0) Modifier.focusRequester(primaryFocus) else Modifier
                        if (override == value) {
                            Button(onClick = { SyncController.setOverride(context, value) }, modifier = mod) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { SyncController.setOverride(context, value) }, modifier = mod) { Text(label) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { refocus = true; SyncService.stop(context) }) { Text("Lichtsync beenden") }
            }
            Spacer(Modifier.height(16.dp))
            AutoStartToggle()
            Spacer(Modifier.height(16.dp))
            Text("Protokoll", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            Column {
                log.takeLast(4).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }

        Column(Modifier.width(240.dp)) {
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

/** "Automatisch starten" switch, persisted in [AppPrefs]. */
@Composable
private fun AutoStartToggle() {
    val context = LocalContext.current
    val prefs = remember { AppPrefs(context) }
    var enabled by remember { mutableStateOf(prefs.autoStart) }
    androidx.tv.material3.ListItem(
        selected = false,
        onClick = {
            enabled = !enabled
            prefs.autoStart = enabled
        },
        headlineContent = { Text("Automatisch starten") },
        supportingContent = { Text("Nach dem Einschalten des Fernsehers und nach Updates") },
        trailingContent = { androidx.tv.material3.Switch(checked = enabled, onCheckedChange = null) },
        modifier = Modifier.width(360.dp),
    )
}

private fun Frame.toBitmap(): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        // ARGB_8888 bitmaps store pixels as RGBA bytes in memory, matching the helper format.
        copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
    }

private fun describe(state: CaptureState): String = when (state) {
    CaptureState.Idle -> "aus"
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
    LightState.Off -> "Lichtsync ist aus"
    LightState.NotConfigured -> "Bridge oder Bereich nicht eingerichtet"
    is LightState.Idle -> "${state.situation.title()} – ${state.action.label()}"
    LightState.Starting -> "Verbinde mit Hue Bridge …"
    is LightState.Streaming -> if (state.frozen) {
        "Licht gehalten · ${state.areaName}"
    } else {
        "AmbiSync synchronisiert · ${state.areaName} · ${state.channels} Kanäle"
    }
    is LightState.SyncBox -> "Sync Box synchronisiert (HDMI)"
    is LightState.Error -> "Fehler: ${state.message}"
}

private fun describe(source: Source?, context: android.content.Context): String = when (source) {
    null -> "–"
    Source.Standby -> "Bildschirm aus"
    is Source.Hdmi -> "HDMI (" + source.inputId.substringAfterLast('/') + ")"
    is Source.TvTuner -> "TV-Programm"
    is Source.App -> runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(source.packageName, 0)).toString()
    }.getOrDefault(source.packageName)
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
