package app.ambisync.ui.status

import app.ambisync.tr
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
    val profileManual by SyncController.profileOverride.collectAsState()
    val hdr by SyncController.hdr.collectAsState()
    val night by SyncController.night.collectAsState()
    val drm by SyncController.protectedContent.collectAsState()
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
            val problem by SyncController.problem.collectAsState()
            if (light != LightState.Off && problem != null && light !is LightState.Error) {
                Spacer(Modifier.height(4.dp))
                Text(problem!!, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                tr("Quelle: ", "Source: ") + describe(source, context) +
                    if (playback != Playback.Unknown) " · ${playback.label()}" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (light is LightState.Streaming) {
                Text(
                    tr("Farbprofil: ${profile.label()}", "Colour profile: ${profile.label()}") +
                        (if (profileManual != null) tr(" (manuell)", " (manual)") else "") + when (hdr) {
                        app.ambisync.core.color.HdrMode.Hdr10 -> tr(" (HDR10 / Dolby Vision erkannt)", " (HDR10 / Dolby Vision detected)")
                        app.ambisync.core.color.HdrMode.Hlg -> tr(" (HLG erkannt)", " (HLG detected)")
                        app.ambisync.core.color.HdrMode.Sdr -> ""
                    } + if (night) tr(" · Nachtmodus", " · night mode") else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (drm) {
                Text(
                    tr("Das Bild ist geschützt (DRM) – die App liefert nur Schwarz, daher keine Lichtfarben.", "The picture is protected (DRM) – the app only delivers black, so there are no light colours."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                tr("Aufnahme: ", "Capture: ") + describe(state),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state is CaptureState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            hint(state)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
            if (light == LightState.Off) {
                Button(onClick = { refocus = true; SyncService.start(context) }, modifier = Modifier.focusRequester(primaryFocus)) {
                    Text(tr("AmbiSync starten", "Start AmbiSync"))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(Override.Auto to tr("Automatisch", "Automatic"), Override.AlwaysOn to tr("Immer an", "Always on"), Override.Off to tr("Aus", "Off")).forEachIndexed { i, (value, label) ->
                        val mod = if (i == 0) Modifier.focusRequester(primaryFocus) else Modifier
                        if (override == value) {
                            Button(onClick = { SyncController.setOverride(context, value) }, modifier = mod) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { SyncController.setOverride(context, value) }, modifier = mod) { Text(label) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            AutoStartToggle()
            if (light != LightState.Off) {
                // Rarely needed, so below the everyday controls: "Aus" above only pauses the sync.
                androidx.tv.material3.ListItem(
                    selected = false,
                    onClick = { refocus = true; SyncService.stop(context) },
                    headlineContent = { Text(tr("Dienst beenden", "Stop service")) },
                    supportingContent = {
                        Text(tr("Stoppt AmbiSync komplett, auch die Erkennung und die Fernbedienungstaste.", "Stops AmbiSync completely, including detection and the remote key."))
                    },
                    modifier = Modifier.width(360.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(tr("Protokoll", "Log"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            Column {
                log.takeLast(4).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }

        Column(Modifier.width(240.dp)) {
            Text(tr("Vorschau", "Preview"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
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
                        contentDescription = tr("Aufgenommenes Bild", "Captured picture"),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(tr("Keine Aufnahme", "No capture"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (colors.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(tr("Lampen", "Lamps"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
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
        headlineContent = { Text(tr("Automatisch starten", "Start automatically")) },
        supportingContent = { Text(tr("Nach dem Einschalten des Fernsehers und nach Updates", "After switching on the TV and after updates")) },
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
    CaptureState.Idle -> tr("aus", "off")
    CaptureState.Connecting -> tr("Verbinde mit der Bildquelle …", "Connecting to the picture source …")
    CaptureState.StartingHelper -> tr("Starte Bildaufnahme …", "Starting capture …")
    is CaptureState.Running -> (if (state.fps < 0.5f) {
        tr("Aufnahme läuft · ${state.width}×${state.height} · Bild unverändert", "Capturing · ${state.width}×${state.height} · picture unchanged")
    } else {
        String.format(Locale.getDefault(), tr("Aufnahme läuft · %d×%d · %.0f fps", "Capturing · %d×%d · %.0f fps"), state.width, state.height, state.fps)
    }) + if (state.source.isNotEmpty()) " · ${state.source}" else ""
    is CaptureState.Error -> tr("Fehler – neuer Versuch in ${state.retryInMs / 1000} s", "Error – retrying in ${state.retryInMs / 1000} s")
}

private fun describe(state: LightState): String = when (state) {
    LightState.Off -> tr("AmbiSync ist aus", "AmbiSync is off")
    LightState.Ready -> tr("AmbiSync läuft – synchronisiert, sobald eine Quelle läuft", "AmbiSync is running – syncs as soon as a source plays")
    LightState.NotConfigured -> tr("Bridge oder Bereich nicht eingerichtet", "Bridge or area not set up")
    is LightState.Idle -> "${state.situation.title()} – ${state.action.label()}"
    LightState.Starting -> tr("Verbinde mit Hue Bridge …", "Connecting to Hue Bridge …")
    is LightState.Streaming -> if (state.frozen) {
        tr("Licht gehalten · ${state.areaName}", "Light held · ${state.areaName}")
    } else {
        tr("AmbiSync synchronisiert · ${state.areaName} · ${state.channels} Kanäle", "AmbiSync is syncing · ${state.areaName} · ${state.channels} channels")
    }
    is LightState.SyncBox -> tr("Sync Box synchronisiert (HDMI)", "Sync Box is syncing (HDMI)")
    is LightState.Foreign -> tr("Eine andere App steuert gerade die Lampen · ${state.areaName} – AmbiSync übernimmt erst danach (oder wenn du im Schnellmenü den Modus wechselst)", "Another app is controlling the lamps · ${state.areaName} – AmbiSync takes over afterwards (or when you change the mode in the quick menu)")
    is LightState.Error -> tr("Fehler: ${state.message}", "Error: ${state.message}")
}

private fun describe(source: Source?, context: android.content.Context): String = when (source) {
    null -> "–"
    Source.Standby -> tr("Bildschirm aus", "Screen off")
    is Source.Hdmi -> "HDMI (" + source.inputId.substringAfterLast('/') + ")"
    is Source.TvTuner -> tr("TV-Programm", "Live TV")
    is Source.App -> runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(source.packageName, 0)).toString()
    }.getOrDefault(source.packageName)
}

private fun hint(state: CaptureState): String? = when (state) {
    CaptureState.Connecting -> tr("Falls am Fernseher eine Debugging-Abfrage erscheint: „Immer zulassen“ wählen.", "If a debugging prompt appears on the TV, choose “Always allow”.")
    is CaptureState.Error -> when (state.reason) {
        CaptureState.Reason.AdbDisabled ->
            tr("Netzwerk-Debugging ist aus. Aktivieren unter Einstellungen → System → Entwickleroptionen.", "Network debugging is off. Enable it under Settings → System → Developer options.")
        CaptureState.Reason.AdbUnauthorized ->
            tr("Die Debugging-Abfrage wurde abgelehnt. Beim nächsten Versuch „Immer zulassen“ wählen.", "The debugging prompt was declined. Choose “Always allow” next time.")
        else -> state.message
    }
    else -> null
}
