package app.ambisync.ui.behavior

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
                scenesError = "Keine Bridge gekoppelt"
            } else {
                runCatching { HueLights(bridge).scenes() }
                    .onSuccess { scenes = it }
                    .onFailure { scenesError = "Szenen konnten nicht geladen werden" }
            }
        }
    }

    fun choose(action: LightAction) {
        store.save(selected, action)
        behavior = store.load()
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text("Verhalten", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            "Was die Lampen tun, wenn gerade nichts synchronisiert wird. Änderungen gelten sofort.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            LazyColumn(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(Situation.entries) { situation ->
                    ListItem(
                        selected = situation == selected,
                        onClick = { selected = situation },
                        headlineContent = { Text(situation.title()) },
                        supportingContent = { Text(behavior.actionFor(situation).label()) },
                        modifier = if (situation == Situation.Paused) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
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
                            "Hue-Szene",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    val list = scenes
                    if (list == null) {
                        item(key = "scenes-loading") {
                            Text(scenesError ?: "Lade Szenen …", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
