package app.ambisync.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import app.ambisync.capture.CaptureEngine
import app.ambisync.data.CaptureSourceStore
import app.ambisync.plugin.FrameSourcePlugins
import app.ambisync.tr
import app.ambisync.ui.LocalAutoFocus

/** Summary for the devices list. */
fun captureSummary(context: android.content.Context): String {
    val choice = CaptureSourceStore(context).choice
    val plugins = FrameSourcePlugins.find(context)
    return when (choice) {
        CaptureSourceStore.AUTO -> plugins.firstOrNull()?.let { tr("Automatisch · ${it.label}", "Automatic · ${it.label}") }
            ?: tr("Automatisch · eingebaut", "Automatic · built-in")
        CaptureSourceStore.BUILTIN -> tr("Eingebaut", "Built-in")
        else -> plugins.firstOrNull { it.id == choice }?.label ?: tr("Plugin fehlt – eingebaut", "Plugin missing – built-in")
    }
}

/**
 * Picture source: the built-in capture or an installed capture plugin (docs/plugins.md).
 * A change restarts the capture so it applies right away.
 */
@Composable
fun CapturePane(onChanged: () -> Unit) {
    val context = LocalContext.current
    val store = remember { CaptureSourceStore(context) }
    var choice by remember { mutableStateOf(store.choice) }
    val plugins = remember { FrameSourcePlugins.find(context) }
    val problems = remember { FrameSourcePlugins.problems(context) }
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }

    fun choose(id: String) {
        if (id == choice) return
        choice = id
        store.choice = id
        CaptureEngine.restart()
        onChanged()
    }

    Column(Modifier.widthIn(max = 680.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            tr(
                "Woher AmbiSync das Fernsehbild bekommt. Aufnahme-Plugins sind eigene Apps, z. B. für einen bestimmten Fernseher.",
                "Where AmbiSync gets the TV picture from. Capture plugins are separate apps, e.g. for one TV model.",
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Option(
            tr("Eingebaut (Standard)", "Built-in (default)"),
            tr("Screenshots über die Debugging-Verbindung", "Screenshots via the debugging connection"),
            choice == CaptureSourceStore.BUILTIN,
            Modifier.focusRequester(firstFocus),
        ) { choose(CaptureSourceStore.BUILTIN) }
        Option(
            tr("Automatisch", "Automatic"),
            tr("Ein installiertes Plugin, sonst die eingebaute Aufnahme", "An installed plugin, otherwise the built-in capture"),
            choice == CaptureSourceStore.AUTO,
        ) { choose(CaptureSourceStore.AUTO) }
        plugins.forEach { p ->
            Option(p.label, tr("Plugin · ${p.component.packageName}", "Plugin · ${p.component.packageName}"), choice == p.id) { choose(p.id) }
        }
        if (plugins.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(tr("Kein Aufnahme-Plugin installiert.", "No capture plugin installed."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        problems.forEach { problem ->
            Text(tr("Ignoriert: ", "Ignored: ") + problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Option(title: String, subtitle: String, checked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { RadioButton(selected = checked, onClick = null) },
    )
}
