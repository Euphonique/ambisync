package app.ambisync.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Card
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

private enum class Entry(val title: String, val subtitle: String) {
    Status("Status", "Bildaufnahme, Vorschau, Verbindung"),
    Sources("Quellen", "Apps und HDMI-Eingänge zuordnen"),
    Behavior("Verhalten", "Pause, Menü, Fernseher aus"),
    Color("Farbe", "Helligkeit, Sättigung, Glättung, HDR"),
    Devices("Geräte", "Hue Bridge, Bereich, Sync Box"),
    Setup("Einrichtung", "Assistenten erneut starten"),
}

/** Home screen with one card per settings area. Areas without a screen yet are inert. */
@Composable
fun HomeScreen(onRunSetup: () -> Unit, onOpenStatus: () -> Unit, onOpenSources: () -> Unit, onOpenBehavior: () -> Unit) {
    val firstCard = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstCard.requestFocus() }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = 40.dp),
    ) {
        Text(
            "AmbiSync",
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 58.dp),
        )
        Spacer(Modifier.height(32.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(horizontal = 58.dp),
        ) {
            itemsIndexed(Entry.entries) { index, entry ->
                Card(
                    onClick = {
                        when (entry) {
                            Entry.Status -> onOpenStatus()
                            Entry.Sources -> onOpenSources()
                            Entry.Behavior -> onOpenBehavior()
                            Entry.Setup -> onRunSetup()
                            else -> Unit
                        }
                    },
                    modifier = Modifier
                        .width(220.dp)
                        .height(130.dp)
                        .then(if (index == 0) Modifier.focusRequester(firstCard) else Modifier),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
