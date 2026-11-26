package app.ambisync.ui.setup

import androidx.compose.foundation.layout.Column
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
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

    Column {
        Button(
            onClick = { connect() },
            enabled = check != AdbCheck.Running,
            modifier = Modifier.focusRequester(buttonFocus),
        ) {
            Text(if (check is AdbCheck.Failed) "Erneut versuchen" else "Verbinden")
        }
        Spacer(Modifier.height(16.dp))
        val (text, isError) = when (val c = check) {
            AdbCheck.NotStarted -> "" to false
            AdbCheck.Running -> "Verbinde … Falls eine Abfrage erscheint: „Immer zulassen“ wählen." to false
            is AdbCheck.Ok -> "Verbunden mit ${c.model}. Weiter geht's." to false
            is AdbCheck.Failed -> when (c.reason) {
                AdbSelfException.Reason.Disabled ->
                    "Netzwerk-Debugging ist aus. Einstellungen → System → Info → 7× auf „Build“ " +
                        "(Entwickleroptionen freischalten), dann in den Entwickleroptionen " +
                        "„USB-Debugging“ und – falls vorhanden – „Netzwerk-Debugging“ aktivieren."
                AdbSelfException.Reason.Unauthorized ->
                    "Die Abfrage wurde abgelehnt oder nicht beantwortet. Bitte erneut versuchen und „Immer zulassen“ wählen."
                AdbSelfException.Reason.Failed -> "Verbindung fehlgeschlagen: ${c.message}"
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
