package app.ambisync.ui.behavior

import app.ambisync.tr
import androidx.compose.foundation.background
import app.ambisync.ui.LocalAutoFocus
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
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Situation
import app.ambisync.data.BehaviorStore
import app.ambisync.hue.HueLights
import app.ambisync.hue.HueScene
import app.ambisync.hue.HueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Two columns: situations on the left, choices for the focused/selected situation on the right.
 * Hue scenes are loaded from the bridge and offered as additional choices.
 */
@Composable
fun BehaviorScreen() {
    val context = LocalContext.current
    val store = remember { BehaviorStore(context) }
    var behavior by remember { mutableStateOf(store.load()) }
    var selected by remember { mutableStateOf(Situation.Paused) }
    var scenes by remember { mutableStateOf<List<HueScene>?>(null) }
    var scenesError by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
        withContext(Dispatchers.IO) {
            val bridge = HueStore(context).load()
            if (bridge == null) {
                scenesError = tr("Keine Bridge gekoppelt", "No bridge paired")
            } else {
                runCatching { HueLights(bridge).scenes() }
                    .onSuccess { scenes = it }
                    .onFailure { scenesError = tr("Szenen konnten nicht geladen werden", "Scenes could not be loaded") }
            }
        }
    }

    var nightSelected by remember { mutableStateOf(false) }

    fun choose(action: LightAction) {
        store.save(selected, action)
        behavior = store.load()
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text(tr("Verhalten", "Behaviour"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Was die Lampen tun, wenn gerade nichts synchronisiert wird. Änderungen gelten sofort.", "What the lamps do when nothing is being synced. Changes apply immediately."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            LazyColumn(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(Situation.entries) { situation ->
                    ListItem(
                        selected = situation == selected && !nightSelected,
                        onClick = { selected = situation; nightSelected = false },
                        headlineContent = { Text(situation.title()) },
                        supportingContent = { Text(behavior.actionFor(situation).label()) },
                        modifier = if (situation == Situation.Paused) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
                item(key = "night") {
                    val night = remember(nightSelected) { app.ambisync.data.NightStore(context) }
                    ListItem(
                        selected = nightSelected,
                        onClick = { nightSelected = true },
                        headlineContent = { Text(tr("Nachtmodus", "Night mode")) },
                        supportingContent = { Text(if (night.enabled) tr("an · ${hm(night.startMinutes)}–${hm(night.endMinutes)}", "on · ${hm(night.startMinutes)}–${hm(night.endMinutes)}") else tr("aus", "off")) },
                    )
                }
            }
            if (nightSelected) NightPane(Modifier.weight(1f)) else Column(Modifier.weight(1f)) {
                Text(selected.explanation(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                val current = behavior.actionFor(selected)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(selected.options(), key = { it.label() }) { option ->
                        Choice(option.label(), null, current == option) { choose(option) }
                    }
                    item(key = "scenes-header") {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            tr("Hue-Szene", "Hue scene"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    val list = scenes
                    if (list == null) {
                        item(key = "scenes-loading") {
                            Text(scenesError ?: tr("Lade Szenen …", "Loading scenes …"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        items(list, key = { it.id }) { scene ->
                            val action = LightAction.Scene(scene.id, scene.name)
                            Choice(scene.name, scene.groupName, (current as? LightAction.Scene)?.id == scene.id) { choose(action) }
                        }
                    }
                }
            }
        }
    }
}

private fun hm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

/** Night mode: dims all profiles in a time window. */
@Composable
private fun NightPane(modifier: Modifier) {
    val context = LocalContext.current
    val store = remember { app.ambisync.data.NightStore(context) }
    var enabled by remember { mutableStateOf(store.enabled) }
    var start by remember { mutableStateOf(store.startMinutes) }
    var end by remember { mutableStateOf(store.endMinutes) }
    var dim by remember { mutableStateOf(store.dim) }

    @Composable
    fun Stepper(title: String, value: String, onStep: (Int) -> Unit) {
        ListItem(
            selected = false,
            onClick = { onStep(+1) },
            headlineContent = { Text(title) },
            trailingContent = { Text("◀ $value ▶") },
            modifier = Modifier.onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { onStep(-1); true }
                    Key.DirectionRight -> { onStep(+1); true }
                    else -> false
                }
            },
        )
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            tr("Dimmt alle Farbprofile in einem Zeitfenster, z. B. abends. Gilt auch über Mitternacht hinweg.", "Dims all colour profiles within a time window, e.g. in the evening. Works across midnight."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        ListItem(
            selected = false,
            onClick = { enabled = !enabled; store.enabled = enabled },
            headlineContent = { Text(tr("Nachtmodus", "Night mode")) },
            trailingContent = { androidx.tv.material3.Switch(checked = enabled, onCheckedChange = null) },
        )
        Stepper(tr("Beginn", "Start"), hm(start)) { d -> start = (start + d * 30 + 1440) % 1440; store.startMinutes = start }
        Stepper(tr("Ende", "End"), hm(end)) { d -> end = (end + d * 30 + 1440) % 1440; store.endMinutes = end }
        Stepper(tr("Helligkeit", "Brightness"), "${(dim * 100).toInt()} %") { d -> dim = (dim + d * 0.1f).coerceIn(0.1f, 1f); store.dim = dim }
    }
}

@Composable
private fun Choice(title: String, subtitle: String?, checked: Boolean, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { RadioButton(selected = checked, onClick = null) },
    )
}
