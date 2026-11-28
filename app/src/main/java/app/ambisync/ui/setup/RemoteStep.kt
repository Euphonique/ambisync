package app.ambisync.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import app.ambisync.remote.KeyAction
import app.ambisync.remote.RemoteKeys
import app.ambisync.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class KeyService { Checking, Enabled, Failed }

/**
 * Optional wizard step: remote keys for sync on/off and the quick menu. The key service (an
 * accessibility service) is switched on via ADB, so the user does not have to find it in the
 * accessibility settings; if that fails, the settings can be opened and the step re-checks.
 */
@Composable
fun RemoteStep() {
    val context = LocalContext.current
    val learning by RemoteKeys.learning.collectAsState()
    val mapped by RemoteKeys.mapped.collectAsState()
    var service by remember { mutableStateOf(KeyService.Checking) }

    LaunchedEffect(Unit) {
        RemoteKeys.load(context)
        service = if (RemoteKeys.isServiceEnabled(context)) {
            KeyService.Enabled
        } else {
            withContext(Dispatchers.IO) {
                runCatching { RemoteKeys.enableServiceViaAdb(context) }
                delay(800)
            }
            if (RemoteKeys.isServiceEnabled(context)) KeyService.Enabled else KeyService.Failed
        }
    }
    // Enabled by hand in the accessibility settings: notice it when the user comes back.
    LaunchedEffect(service) {
        while (service == KeyService.Failed) {
            delay(2_000)
            if (RemoteKeys.isServiceEnabled(context)) service = KeyService.Enabled
        }
    }
    DisposableEffect(Unit) { onDispose { RemoteKeys.cancelLearning() } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 640.dp)) {
        when (service) {
            KeyService.Checking -> StatusLine(tr("Richte den Tasten-Dienst ein …", "Setting up the key service …"))
            KeyService.Failed -> {
                StatusLine(
                    tr(
                        "Der Tasten-Dienst ließ sich nicht automatisch einschalten. Öffne die Bedienungshilfen und schalte „AmbiSync Fernbedienungstaste“ ein – danach mit „Zurück“ hierher.",
                        "The key service could not be switched on automatically. Open the accessibility settings and enable “AmbiSync remote key” – then come back with Back.",
                    ),
                    error = true,
                )
                Button(onClick = { SystemSettings.open(context, android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
                    Text(tr("Bedienungshilfen öffnen", "Open accessibility settings"))
                }
            }
            KeyService.Enabled -> KeyAction.entries.forEach { action ->
                val key = mapped[action]
                // One row per action that never disappears, so it keeps the focus while learning.
                ListItem(
                    selected = false,
                    onClick = {
                        when {
                            learning == action -> RemoteKeys.cancelLearning()
                            learning == null -> RemoteKeys.startLearning(action)
                        }
                    },
                    headlineContent = { Text(action.title) },
                    supportingContent = {
                        Text(
                            when {
                                learning == action -> tr("Drücke jetzt die gewünschte Taste … (OK bricht ab)", "Press the key you want now … (OK cancels)")
                                key != null -> tr("Taste: ${RemoteKeys.keyName(key)} – OK zum Ändern", "Key: ${RemoteKeys.keyName(key)} – OK to change")
                                else -> tr("Keine Taste – OK drücken, dann die Taste", "No key – press OK, then the key")
                            },
                        )
                    },
                )
            }
        }
    }
}
