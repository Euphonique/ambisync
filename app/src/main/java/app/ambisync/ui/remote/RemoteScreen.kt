package app.ambisync.ui.remote

import app.ambisync.tr
import androidx.compose.foundation.background
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.remote.KeyAction
import app.ambisync.remote.RemoteKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun KeyAction.explanation() = when (this) {
    KeyAction.ToggleSync -> tr("Schaltet den Lichtsync überall ein und aus – auch in Plex oder auf HDMI.", "Switches the light sync on and off everywhere – also in Plex or on HDMI.")
    KeyAction.QuickMenu -> tr("Öffnet von rechts ein Schnellmenü mit Sync, Helligkeit, Farbintensität und mehr – auch während der Wiedergabe.", "Opens a quick menu from the right with sync, brightness, colour intensity and more – also during playback.")
}

@Composable
fun RemoteScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val learning by RemoteKeys.learning.collectAsState()
    val mapped by RemoteKeys.mapped.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        RemoteKeys.load(context)
        withFrameNanos { }
        if (autoFocus) runCatching { focus.requestFocus() }
    }
    DisposableEffect(Unit) { onDispose { RemoteKeys.cancelLearning() } }

    fun startLearning(action: KeyAction) {
        busy = true
        message = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (RemoteKeys.isServiceEnabled(context)) true
                else runCatching { RemoteKeys.enableServiceViaAdb(context) }.isSuccess.also { Thread.sleep(800) }
            }
            busy = false
            if (ok && RemoteKeys.isServiceEnabled(context)) {
                RemoteKeys.startLearning(action)
            } else {
                message = tr("Der Tasten-Dienst konnte nicht aktiviert werden. Ist Debugging (ADB) freigegeben?", "The key service could not be enabled. Is debugging (ADB) allowed?")
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text(tr("Fernbedienung", "Remote control"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Gut geeignet sind die Farbtasten (rot, grün, gelb, blau). Eine zugewiesene Taste verliert ihre bisherige ", "The colour keys (red, green, yellow, blue) work well. An assigned key loses its previous ") +
                tr("Funktion. Ist eine Taste schon von einer anderen App belegt, kommt sie bei AmbiSync eventuell nicht an.", "function. If another app already uses a key, AmbiSync may not receive it."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        KeyAction.entries.forEachIndexed { index, action ->
            Spacer(Modifier.height(28.dp))
            Text(action.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(4.dp))
            Text(action.explanation(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val key = mapped[action]
            Text(
                when {
                    learning == action -> tr("Drücke jetzt die gewünschte Taste …", "Press the key you want now …")
                    key != null -> tr("Taste: ${RemoteKeys.keyName(key)}", "Key: ${RemoteKeys.keyName(key)}")
                    else -> tr("Keine Taste festgelegt", "No key set")
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (learning == action) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                val mod = if (index == 0) Modifier.focusRequester(focus) else Modifier
                // One button that changes its label (and is never disabled), so it keeps the focus.
                Button(
                    onClick = {
                        when {
                            learning == action -> RemoteKeys.cancelLearning()
                            busy || learning != null -> Unit
                            else -> startLearning(action)
                        }
                    },
                    modifier = mod,
                ) {
                    Text(
                        when {
                            learning == action -> tr("Abbrechen", "Cancel")
                            busy -> tr("Bitte warten …", "Please wait …")
                            key == null -> tr("Taste festlegen", "Set key")
                            else -> tr("Andere Taste", "Change key")
                        },
                    )
                }
                if (key != null && learning != action) {
                    OutlinedButton(onClick = { RemoteKeys.clear(context, action) }) { Text(tr("Entfernen", "Remove")) }
                }
            }
        }
    }
}
