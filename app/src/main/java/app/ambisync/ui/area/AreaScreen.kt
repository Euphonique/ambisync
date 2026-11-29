package app.ambisync.ui.area

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.ambisync.tr
import app.ambisync.ui.devices.LampsPane
import app.ambisync.ui.setup.AreaStep

/**
 * Main menu page "Bereich": choose the entertainment area (full width, with both sketch views)
 * and open the lamp roles of the chosen area as a drill-down page.
 */
@Composable
fun AreaScreen() {
    var opened by remember { mutableStateOf<app.ambisync.hue.EntertainmentArea?>(null) }
    var returnTo by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }

    opened?.let { area ->
        LampsPane(area, onBack = { opened = null; returnTo = area.id; version++ })
        return
    }

    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp)) {
        Text(tr("Bereich", "Area"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("OK öffnet einen Bereich: dort auswählen und die Rolle jeder Lampe festlegen.", "OK opens an area: select it there and set the role of each lamp."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        version.let { }
        androidx.compose.runtime.key(version) {
            AreaStep(
                onSelectionChanged = { },
                listModifier = Modifier.fillMaxHeight(),
                sketchHeight = 76.dp,
                onOpen = { opened = it },
                focusAreaId = returnTo,
            )
        }
    }
}
