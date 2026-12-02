package app.ambisync.ui.main

import app.ambisync.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.sync.LightState
import app.ambisync.sync.SyncController
import app.ambisync.ui.LocalAutoFocus
import app.ambisync.ui.behavior.BehaviorScreen
import app.ambisync.ui.color.ColorScreen
import app.ambisync.ui.devices.DevicesScreen
import app.ambisync.ui.remote.RemoteScreen
import app.ambisync.ui.sources.SourcesScreen
import app.ambisync.ui.status.StatusScreen

enum class Section(val title: String) {
    Status("Status"),
    Sources(tr("Quellen", "Sources")),
    Area(tr("Bereich", "Area")),
    Behavior(tr("Verhalten", "Behaviour")),
    Color(tr("Farbe", "Colour")),
    Remote(tr("Fernbedienung", "Remote control")),
    Devices(tr("Geräte", "Devices")),
    Setup(tr("Einrichtung", "Setup")),
}

/**
 * Main layout, matching the setup wizard: menu rail on the left, a vertical divider, page content
 * on the right. Moving through the rail switches the content; ▶ enters it, Back returns to the rail.
 */
@Composable
fun MainScreen(
    section: Section,
    onSectionChanged: (Section) -> Unit,
    onRunSetup: () -> Unit,
    onCalibrate: () -> Unit = {},
) {
    val railFocus = remember { Section.entries.associateWith { FocusRequester() } }
    var railHasFocus by remember { mutableStateOf(true) }
    // The page only changes when the user moves up/down *within* the rail. Focus can also land in
    // the rail by itself (a focused button in a page disappears or gets disabled); then the page
    // must stay. [railNavAt] is the time of the last ▲/▼ pressed while the rail had focus.
    val railNavAt = remember { longArrayOf(0L) }

    // The content follows the rail with a short delay, so scrolling through the rail does not
    // build every page on the way (some pages are expensive on TV hardware and made the rail stutter).
    var shown by remember { mutableStateOf(section) }
    LaunchedEffect(section) {
        if (shown != section) {
            kotlinx.coroutines.delay(CONTENT_DELAY_MS)
            shown = section
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { railFocus.getValue(section).requestFocus() }
    }
    // Back inside the content goes to the rail; Back in the rail leaves the app (default).
    BackHandler(enabled = !railHasFocus) {
        runCatching { railFocus.getValue(section).requestFocus() }
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && railHasFocus && (e.key == Key.DirectionUp || e.key == Key.DirectionDown)) {
                    railNavAt[0] = android.os.SystemClock.uptimeMillis()
                }
                false
            },
    ) {
        Rail(
            selected = section,
            focusRequesters = railFocus,
            onFocused = { s ->
                if (android.os.SystemClock.uptimeMillis() - railNavAt[0] < 500) {
                    onSectionChanged(s)
                } else if (s != section) {
                    // Focus arrived from elsewhere (fallback, ◀ from the page): keep the page and
                    // put the focus on its rail entry.
                    runCatching { railFocus.getValue(section).requestFocus() }
                }
            },
            onClick = { if (it == Section.Setup) onRunSetup() },
            modifier = Modifier
                .width(268.dp)
                .fillMaxHeight()
                .padding(start = 40.dp, end = 16.dp, top = 40.dp)
                .onFocusChanged { railHasFocus = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    // ▶ before the delayed content switch happened: show the page first, enter with the next ▶.
                    if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && shown != section) {
                        shown = section
                        true
                    } else {
                        false
                    }
                },
        )
        Box(
            Modifier
                .padding(vertical = 40.dp)
                .width(1.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)),
        )
        Box(Modifier.weight(1f).fillMaxHeight()) {
            CompositionLocalProvider(LocalAutoFocus provides false) {
                when (shown) {
                    Section.Status -> StatusScreen()
                    Section.Sources -> SourcesScreen()
                    Section.Area -> app.ambisync.ui.area.AreaScreen()
                    Section.Behavior -> BehaviorScreen()
                    Section.Color -> ColorScreen(onCalibrate)
                    Section.Remote -> RemoteScreen()
                    Section.Devices -> DevicesScreen()
                    Section.Setup -> SetupPage(onRunSetup)
                }
            }
        }
    }
}

private const val CONTENT_DELAY_MS = 150L

@Composable
private fun Rail(
    selected: Section,
    focusRequesters: Map<Section, FocusRequester>,
    onFocused: (Section) -> Unit,
    onClick: (Section) -> Unit,
    modifier: Modifier,
) {
    val light by SyncController.state.collectAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(app.ambisync.R.drawable.ambisync_symbol),
                contentDescription = null,
                modifier = Modifier.size(width = 40.dp, height = 37.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text("AmbiSync", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
        }
        Spacer(Modifier.height(4.dp))
        Row {
            val active = light is LightState.Streaming || light is LightState.SyncBox
            val problem by SyncController.problem.collectAsState()
            val failed = problem != null || light is LightState.Error
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .size(8.dp)
                    .background(
                        when {
                            failed && light != LightState.Off -> MaterialTheme.colorScheme.error
                            active -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        CircleShape,
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    light == LightState.Off -> tr("AmbiSync aus", "AmbiSync off")
                    failed -> tr("Fehler – siehe Status", "Error – see Status")
                    active -> tr("Synchronisiert", "Syncing")
                    else -> tr("Bereit", "Ready")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (failed && light != LightState.Off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
        Section.entries.forEach { s ->
            val isSelected = s == selected
            ListItem(
                selected = isSelected,
                onClick = { onClick(s) },
                headlineContent = {
                    Text(
                        s.title,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                    )
                },
                modifier = Modifier
                    .focusRequester(focusRequesters.getValue(s))
                    .onFocusChanged { if (it.isFocused) onFocused(s) },
            )
        }
    }
}

@Composable
private fun SetupPage(onRunSetup: () -> Unit) {
    Column(Modifier.padding(start = 40.dp, end = 48.dp, top = 40.dp)) {
        Text(tr("Einrichtung", "Setup"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(16.dp))
        Text(
            tr("Der Assistent führt noch einmal durch Debugging-Freigabe, Bridge, Entertainment-Bereich, Sync Box und Quellen. ", "The assistant guides you again through debugging, bridge, entertainment area, Sync Box and sources. ") +
                tr("Bestehende Kopplungen bleiben erhalten.", "Existing pairings are kept."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRunSetup) { Text(tr("Assistent starten", "Start setup assistant")) }
    }
}
