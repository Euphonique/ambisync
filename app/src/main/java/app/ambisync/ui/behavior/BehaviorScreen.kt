package app.ambisync.ui.behavior

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.RadioButton
import androidx.tv.material3.Text
import app.ambisync.core.orchestrator.LightAction
import app.ambisync.core.orchestrator.Situation
import app.ambisync.data.BehaviorStore
import app.ambisync.data.NightStore
import app.ambisync.hue.HueLights
import app.ambisync.hue.HueScene
import app.ambisync.hue.HueStore
import app.ambisync.tr
import app.ambisync.ui.scrollbar
import app.ambisync.ui.LocalAutoFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An entry of the behaviour list: one of the situations, or the night mode. */
private sealed interface Entry {
    data class Of(val situation: Situation) : Entry
    data object Night : Entry
}

private val entries: List<Entry> = Situation.entries.map { Entry.Of(it) } + Entry.Night

/**
 * Behaviour settings as a drill-down (like the Android TV settings): a calm list with the current
 * choice per entry; OK opens the choices for that entry in place, Back returns to the list.
 * Never more than two levels side by side (menu rail + this page).
 */
@Composable
fun BehaviorScreen() {
    val context = LocalContext.current
    val store = remember { BehaviorStore(context) }
    val night = remember { NightStore(context) }
    var behavior by remember { mutableStateOf(store.load()) }
    var opened by remember { mutableStateOf<Entry?>(null) }
    /** Entry to focus when coming back from the detail view. */
    var returnTo by remember { mutableStateOf<Entry?>(null) }
    var nightVersion by remember { mutableStateOf(0) }
    var scenes by remember { mutableStateOf<List<HueScene>?>(null) }
    var scenesError by remember { mutableStateOf<String?>(null) }
    val listFocus = remember { entries.associateWith { FocusRequester() } }
    val detailFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current

    LaunchedEffect(Unit) {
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
    // Focus handling between list and detail: the user moved there, so focusing is wanted.
    LaunchedEffect(opened) {
        withFrameNanos { }
        val target = opened
        if (target != null) {
            runCatching { detailFocus.requestFocus() }
        } else {
            val back = returnTo
            if (back != null) runCatching { listFocus.getValue(back).requestFocus() }
            else if (autoFocus) runCatching { listFocus.getValue(entries.first()).requestFocus() }
        }
    }
    BackHandler(enabled = opened != null) {
        returnTo = opened
        opened = null
        nightVersion++
    }

    fun choose(situation: Situation, action: LightAction) {
        store.save(situation, action)
        behavior = store.load()
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        when (val e = opened) {
            null -> {
                Text(tr("Verhalten", "Behaviour"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                Text(
                    tr("Was die Lampen tun, wenn gerade nichts synchronisiert wird.", "What the lamps do when nothing is being synced."),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(entries, key = { it.toString() }) { entry ->
                        nightVersion.let { }
                        val (title, value) = when (entry) {
                            is Entry.Of -> entry.situation.title() to behavior.actionFor(entry.situation).label()
                            Entry.Night -> tr("Nachtmodus", "Night mode") to
                                if (night.enabled) "${hm(night.startMinutes)}–${hm(night.endMinutes)}" else tr("aus", "off")
                        }
                        ListItem(
                            selected = false,
                            onClick = { opened = entry },
                            headlineContent = { Text(title) },
                            // Default content colour: readable both focused (light) and unfocused (dark).
                            trailingContent = { Text("$value  ›") },
                            modifier = Modifier.focusRequester(listFocus.getValue(entry)),
                        )
                    }
                    item(key = "drm") {
                        val prefs = remember { app.ambisync.data.AppPrefs(context) }
                        var drm by remember { mutableStateOf(prefs.drmNotice) }
                        ListItem(
                            selected = false,
                            onClick = { drm = !drm; prefs.drmNotice = drm },
                            headlineContent = { Text(tr("Hinweis bei geschützten Inhalten", "Notice for protected content")) },
                            supportingContent = {
                                Text(tr("Kurze Meldung, wenn eine App (z. B. Apple TV) wegen DRM nur Schwarz liefert", "Short notice when an app (e.g. Apple TV) only delivers black because of DRM"))
                            },
                            trailingContent = { androidx.tv.material3.Switch(checked = drm, onCheckedChange = null) },
                        )
                    }
                }
            }

            else -> {
                val title = if (e is Entry.Of) e.situation.title() else tr("Nachtmodus", "Night mode")
                val explanation = if (e is Entry.Of) e.situation.explanation() else tr(
                    "Dimmt alle Farbprofile in einem Zeitfenster, z. B. abends. Gilt auch über Mitternacht hinweg.",
                    "Dims all colour profiles within a time window, e.g. in the evening. Works across midnight.",
                )
                Text("‹  $title", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                Text(explanation, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                if (e is Entry.Of) {
                    val situation = e.situation
                    val current = behavior.actionFor(situation)
                    val options = situation.options()
                    // Focus the current choice, so OK/Back without moving keeps everything as it is.
                    val focusIndex = options.indexOf(current)
                    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                    LazyColumn(
                        Modifier.scrollbar(listState, MaterialTheme.colorScheme.onSurfaceVariant).padding(end = 14.dp),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(options, key = { it.label() }) { option ->
                            val focus = option == current || (focusIndex < 0 && option == options.first())
                            Choice(
                                option.label(), null, current == option,
                                modifier = if (focus) Modifier.focusRequester(detailFocus) else Modifier,
                            ) { choose(situation, option) }
                        }
                        item(key = "scenes-header") {
                            Spacer(Modifier.height(12.dp))
                            Text(tr("Hue-Szene", "Hue scene"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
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
                                Choice(scene.name, scene.groupName, (current as? LightAction.Scene)?.id == scene.id) { choose(situation, action) }
                            }
                        }
                    }
                } else {
                    NightPane(Modifier, detailFocus)
                }
            }
        }
    }
}

private fun hm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

/** Night mode: dims all profiles in a time window. */
@Composable
private fun NightPane(modifier: Modifier, firstFocus: FocusRequester) {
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
        ListItem(
            selected = false,
            onClick = { enabled = !enabled; store.enabled = enabled },
            modifier = Modifier.focusRequester(firstFocus),
            headlineContent = { Text(tr("Nachtmodus", "Night mode")) },
            trailingContent = { androidx.tv.material3.Switch(checked = enabled, onCheckedChange = null) },
        )
        Stepper(tr("Beginn", "Start"), hm(start)) { d -> start = (start + d * 30 + 1440) % 1440; store.startMinutes = start }
        Stepper(tr("Ende", "End"), hm(end)) { d -> end = (end + d * 30 + 1440) % 1440; store.endMinutes = end }
        Stepper(tr("Helligkeit", "Brightness"), "${(dim * 100).toInt()} %") { d -> dim = (dim + d * 0.1f).coerceIn(0.1f, 1f); store.dim = dim }
    }
}

@Composable
private fun Choice(title: String, subtitle: String?, checked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { RadioButton(selected = checked, onClick = null) },
    )
}
