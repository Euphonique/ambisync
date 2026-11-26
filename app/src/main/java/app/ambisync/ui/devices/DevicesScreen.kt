package app.ambisync.ui.devices

import app.ambisync.tr
import androidx.compose.foundation.background
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.hue.HueStore
import app.ambisync.syncbox.SyncBoxStore
import app.ambisync.ui.setup.AdbStep
import app.ambisync.ui.setup.AreaStep
import app.ambisync.ui.setup.BridgeStep
import app.ambisync.ui.setup.SyncBoxStep

private enum class Device(val title: String) { Bridge("Hue Bridge"), Area(tr("Entertainment-Bereich", "Entertainment area")), SyncBox("Hue Sync Box"), Adb("Debugging (ADB)") }

/** Devices overview; the detail pane reuses the setup wizard steps. */
@Composable
fun DevicesScreen() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(Device.Bridge) }
    // Bumped when something changes so the summaries on the left refresh.
    var version by remember { mutableIntStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    // Detail panes may take focus only after the user picked a device.
    var detailFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }

    fun summary(device: Device): String {
        version.let { }
        return when (device) {
            Device.Bridge -> HueStore(context).bridgeSummary() ?: tr("nicht gekoppelt", "not paired")
            Device.Area -> HueStore(context).areaName ?: tr("nicht gewählt", "not selected")
            Device.SyncBox -> SyncBoxStore(context).summary() ?: tr("nicht gekoppelt (optional)", "not paired (optional)")
            Device.Adb -> tr("Verbindung zum Fernseher prüfen", "Check connection to the TV")
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text(tr("Geräte", "Devices"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            Column(Modifier.width(230.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Device.entries.forEach { device ->
                    ListItem(
                        selected = device == selected,
                        onClick = { selected = device; detailFocus = true; version++ },
                        headlineContent = { Text(device.title) },
                        supportingContent = { Text(summary(device)) },
                        modifier = if (device == Device.Bridge) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                key(selected) {
                  androidx.compose.runtime.CompositionLocalProvider(LocalAutoFocus provides (autoFocus || detailFocus)) {
                    when (selected) {
                        Device.Bridge -> BridgeStep(onPairedChanged = { version++ })
                        Device.Area -> AreaStep(onSelectionChanged = { version++ }, listModifier = Modifier.fillMaxHeight())
                        Device.SyncBox -> SyncBoxStep()
                        Device.Adb -> AdbStep(onConnected = { version++ })
                    }
                  }
                }
            }
        }
    }
}
