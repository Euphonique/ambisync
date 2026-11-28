package app.ambisync.ui.setup

import app.ambisync.tr
import androidx.compose.foundation.layout.Column
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.tv.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.adb.AdbSelfClient
import app.ambisync.adb.AdbSelfException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface AdbCheck {
    data object NotStarted : AdbCheck
    data object Running : AdbCheck
    data class Ok(val model: String) : AdbCheck
    data class Failed(val reason: AdbSelfException.Reason, val message: String) : AdbCheck
}

/** Connects to the device's own adbd once, which triggers the authorization dialog. */
@Composable
fun AdbStep(onConnected: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var check by remember { mutableStateOf<AdbCheck>(AdbCheck.NotStarted) }
    val buttonFocus = remember { FocusRequester() }

    fun connect() {
                check = AdbCheck.Running
                scope.launch {
                    check = withContext(Dispatchers.IO) {
                        try {
                            // Generous read timeout: the user has to confirm the dialog.
                            AdbSelfClient(context).connect(socketTimeoutMs = 120_000).use { dadb ->
                                AdbCheck.Ok(dadb.shell("getprop ro.product.model").output.trim())
                            }
                        } catch (e: Exception) {
                            val error = AdbSelfException.from(e)
                            AdbCheck.Failed(error.reason, error.message ?: "")
                        }
                    }
                    if (check is AdbCheck.Ok) onConnected()
                }
    }

    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        if (autoFocus) runCatching { buttonFocus.requestFocus() }
        // Already set up before (e.g. wizard re-run): verify silently. First run waits for the button.
        if (AdbSelfClient(context).hasKey()) connect()
    }

    // Network debugging still off: check every few seconds (also catches the return from the
    // settings) and connect as soon as the port opens; the authorisation prompt then appears.
    val disabled = (check as? AdbCheck.Failed)?.reason == AdbSelfException.Reason.Disabled
    var devOptions by remember { mutableStateOf(SystemSettings.developerOptionsEnabled(context)) }
    LaunchedEffect(disabled) {
        while (disabled) {
            kotlinx.coroutines.delay(3_000)
            devOptions = SystemSettings.developerOptionsEnabled(context)
            if (withContext(Dispatchers.IO) { SystemSettings.adbPortOpen() }) {
                connect()
                break
            }
        }
    }

    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                // Not disabled while running (a disabled button loses the focus); repeated clicks are ignored.
                onClick = { if (check != AdbCheck.Running) connect() },
                modifier = Modifier.focusRequester(buttonFocus),
            ) {
                Text(if (check is AdbCheck.Failed) tr("Erneut versuchen", "Try again") else tr("Verbinden", "Connect"))
            }
            if (disabled) {
                OutlinedButton(onClick = {
                    SystemSettings.open(
                        context,
                        if (devOptions) android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                        else android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS,
                    )
                }) {
                    Text(if (devOptions) tr("Entwickleroptionen öffnen", "Open developer options") else tr("Geräteinfo öffnen", "Open device info"))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        val (text, isError) = when (val c = check) {
            AdbCheck.NotStarted -> "" to false
            AdbCheck.Running -> tr("Verbinde … Falls eine Abfrage erscheint: „Immer zulassen“ wählen.", "Connecting … If a prompt appears, choose “Always allow”.") to false
            is AdbCheck.Ok -> tr("Verbunden mit ${c.model}. Weiter geht's.", "Connected to ${c.model}. Let's continue.") to false
            is AdbCheck.Failed -> when (c.reason) {
                AdbSelfException.Reason.Disabled ->
                    if (devOptions) {
                        tr(
                            "Netzwerk-Debugging ist aus. Öffne die Entwickleroptionen und aktiviere „USB-Debugging“ und – falls vorhanden – „Netzwerk-Debugging“. Danach mit „Zurück“ hierher: AmbiSync verbindet sich automatisch.",
                            "Network debugging is off. Open the developer options and enable “USB debugging” and – if available – “Network debugging”. Then come back with Back: AmbiSync connects automatically.",
                        )
                    } else {
                        tr(
                            "Netzwerk-Debugging ist aus. Öffne die Geräteinfo und drücke 7× auf „Build“, um die Entwickleroptionen freizuschalten. Danach mit „Zurück“ hierher – dann erscheint „Entwickleroptionen öffnen“.",
                            "Network debugging is off. Open the device info and press “Build” 7 times to unlock the developer options. Then come back with Back – “Open developer options” appears.",
                        )
                    }
                AdbSelfException.Reason.Unauthorized ->
                    tr("Die Abfrage wurde abgelehnt oder nicht beantwortet. Bitte erneut versuchen und „Immer zulassen“ wählen.", "The prompt was declined or not answered. Please try again and choose “Always allow”.")
                AdbSelfException.Reason.Failed -> tr("Verbindung fehlgeschlagen: ${c.message}", "Connection failed: ${c.message}")
            } to true
        }
        if (text.isNotEmpty()) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                modifier = Modifier.widthIn(max = 640.dp),
            )
        }
    }
}
