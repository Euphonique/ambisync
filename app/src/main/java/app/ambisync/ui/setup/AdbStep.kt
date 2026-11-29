package app.ambisync.ui.setup

import app.ambisync.tr
import androidx.compose.foundation.layout.Column
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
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
import app.ambisync.adb.WirelessAdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface AdbCheck {
    data object NotStarted : AdbCheck
    data object Running : AdbCheck
    data class Ok(val model: String) : AdbCheck
    data class Failed(val reason: AdbSelfException.Reason, val message: String) : AdbCheck
}

/** Where the user is on the way to a working ADB connection (drives the checklist). */
private enum class AdbStage { Unlock, Enable, EnablePairing, Pair, Allow, Done }

/**
 * Connects to the device's own adbd once, which triggers the authorization dialog.
 * If network debugging is off, a checklist guides through the three manual steps with one
 * button that always does the next thing; each step is ticked off as soon as the app sees it done.
 */
@Composable
fun AdbStep(onConnected: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var check by remember { mutableStateOf<AdbCheck>(AdbCheck.NotStarted) }
    val buttonFocus = remember { FocusRequester() }

    fun connect() {
        if (check == AdbCheck.Running) return
        check = AdbCheck.Running
        scope.launch {
            check = withContext(Dispatchers.IO) {
                try {
                    // The user has to confirm the dialog; a declined prompt is never answered by adbd.
                    AdbSelfClient(context).connect(socketTimeoutMs = 60_000).use { dadb ->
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

    // Network debugging still off: re-check every few seconds and right after returning from the
    // settings; connect as soon as the port opens (the authorisation prompt then appears).
    val disabled = (check as? AdbCheck.Failed)?.reason == AdbSelfException.Reason.Disabled
    var devOptions by remember { mutableStateOf(SystemSettings.developerOptionsEnabled(context)) }
    var usbDebugging by remember { mutableStateOf(SystemSettings.usbDebuggingEnabled(context)) }
    // Devices with "wireless debugging" only (pairing code, random port).
    var wireless by remember { mutableStateOf(WirelessAdb.supported && WirelessAdb.wirelessDebuggingOn(context)) }
    var pairingService by remember { mutableStateOf(WirelessAdb.pairingServiceEnabled(context)) }
    var paired by remember { mutableStateOf(WirelessAdb.isPaired(context)) }
    var recheck by remember { mutableStateOf(0) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) recheck++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(disabled, recheck) {
        while (disabled) {
            devOptions = SystemSettings.developerOptionsEnabled(context)
            usbDebugging = SystemSettings.usbDebuggingEnabled(context)
            wireless = WirelessAdb.supported && WirelessAdb.wirelessDebuggingOn(context)
            pairingService = WirelessAdb.pairingServiceEnabled(context)
            paired = WirelessAdb.isPaired(context)
            // Paired via wireless debugging: connect() opens the classic port through TLS.
            if (paired || withContext(Dispatchers.IO) { SystemSettings.adbPortOpen() }) {
                connect()
                break
            }
            kotlinx.coroutines.delay(3_000)
        }
    }

    val stage = when {
        check is AdbCheck.Ok -> AdbStage.Done
        !disabled -> AdbStage.Allow
        !devOptions -> AdbStage.Unlock
        wireless && !paired && !pairingService -> AdbStage.EnablePairing
        wireless && !paired -> AdbStage.Pair
        else -> AdbStage.Enable
    }
    Column {
        if (disabled || (check is AdbCheck.Failed) || check == AdbCheck.Running) {
            Checklist(stage, usbDebugging, wireless)
            Spacer(Modifier.height(16.dp))
        }
        // One button that always does the next step (same composable, only the label changes).
        Button(
            onClick = {
                when (stage) {
                    AdbStage.Unlock -> SystemSettings.open(context, android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)
                    AdbStage.Enable, AdbStage.Pair -> SystemSettings.open(context, android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    AdbStage.EnablePairing -> SystemSettings.open(context, android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    AdbStage.Allow, AdbStage.Done -> connect()
                }
            },
            modifier = Modifier.focusRequester(buttonFocus),
        ) {
            Text(
                when (stage) {
                    AdbStage.Unlock -> tr("Geräteinfo öffnen", "Open device info")
                    AdbStage.Enable, AdbStage.Pair -> tr("Entwickleroptionen öffnen", "Open developer options")
                    AdbStage.EnablePairing -> tr("Bedienungshilfen öffnen", "Open accessibility")
                    AdbStage.Allow -> if (check is AdbCheck.Failed) tr("Erneut verbinden", "Connect again") else tr("Verbinden", "Connect")
                    AdbStage.Done -> tr("Verbunden ✓", "Connected ✓")
                },
            )
        }
        Spacer(Modifier.height(16.dp))
        val (text, isError) = when (val c = check) {
            AdbCheck.NotStarted -> "" to false
            AdbCheck.Running -> tr(
                "Verbinde … In der Abfrage zuerst den Haken bei „Immer zulassen“ setzen, dann „Zulassen“ wählen.",
                "Connecting … In the prompt, first tick “Always allow”, then choose “Allow”.",
            ) to false
            is AdbCheck.Ok -> tr("Verbunden mit ${c.model}. Weiter geht's.", "Connected to ${c.model}. Let's continue.") to false
            is AdbCheck.Failed -> when (c.reason) {
                AdbSelfException.Reason.Disabled -> "" to false
                AdbSelfException.Reason.Unauthorized -> tr(
                    "Die Abfrage wurde abgelehnt oder nicht beantwortet. Bitte erneut verbinden, den Haken bei „Immer zulassen“ setzen und „Zulassen“ wählen.",
                    "The prompt was declined or not answered. Please connect again, tick “Always allow” and choose “Allow”.",
                ) to true
                AdbSelfException.Reason.Failed -> tr("Verbindung fehlgeschlagen: ${c.message}", "Connection failed: ${c.message}") to true
            }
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

/** The three manual steps, ticked off as they are done; the current one is highlighted. */
@Composable
private fun Checklist(stage: AdbStage, usbDebugging: Boolean, wireless: Boolean) {
    val items = listOf(
        AdbStage.Unlock to tr(
            "Entwickleroptionen freischalten: In der Geräteinfo 7× OK auf den letzten Eintrag „Android TV OS-Build“ (manchmal nur „Build“) drücken, bis „Du bist jetzt Entwickler“ erscheint. Dann mit „Zurück“ hierher.",
            "Unlock developer options: in the device info, press OK 7 times on the last entry “Android TV OS build” (sometimes just “Build”) until “You are now a developer” appears. Then come back with Back.",
        ),
    ) + if (wireless) listOf(
        AdbStage.Enable to tr(
            "„Kabelloses Debugging“ einschalten (nur im WLAN möglich). Bei der Abfrage „In diesem Netzwerk immer zulassen“ anhaken.",
            "Turn on “Wireless debugging” (only possible on Wi-Fi). In the prompt, tick “Always allow on this network”.",
        ),
        AdbStage.EnablePairing to tr(
            "In den Bedienungshilfen „AmbiSync-Kopplung“ einschalten. Sie liest nur den Kopplungscode und schaltet sich danach selbst aus.",
            "In accessibility, turn on “AmbiSync pairing”. It only reads the pairing code and switches itself off afterwards.",
        ),
        AdbStage.Pair to tr(
            "In den Entwickleroptionen „Kabelloses Debugging“ öffnen und „Gerät mit Kopplungscode koppeln“ wählen. AmbiSync koppelt sich dann automatisch.",
            "In the developer options, open “Wireless debugging” and choose “Pair device with pairing code”. AmbiSync then pairs automatically.",
        ),
    ) else listOf(
        AdbStage.Enable to if (usbDebugging && stage == AdbStage.Enable) tr(
            "Debugging einschalten: „USB-Debugging“ ist schon an – auf diesem Gerät fehlt noch „Netzwerk-Debugging“ (je nach Hersteller auch „ADB über Netzwerk“). Gibt es nur „Kabelloses Debugging“, dieses einschalten. Dann mit „Zurück“ hierher.",
            "Turn on debugging: “USB debugging” is already on – this device still needs “Network debugging” (depending on the maker also “ADB over network”). If there is only “Wireless debugging”, turn that on. Then come back with Back.",
        ) else tr(
            "Debugging einschalten: In den Entwickleroptionen „USB-Debugging“ und – falls vorhanden – „Netzwerk-Debugging“ aktivieren. Gibt es nur „Kabelloses Debugging“, dieses einschalten. Dann mit „Zurück“ hierher.",
            "Turn on debugging: in the developer options, enable “USB debugging” and – if available – “Network debugging”. If there is only “Wireless debugging”, turn that on. Then come back with Back.",
        ),
        AdbStage.Allow to tr(
            "Zugriff erlauben: In der Abfrage den Haken bei „Immer zulassen“ setzen und „Zulassen“ wählen.",
            "Allow access: in the prompt, tick “Always allow” and choose “Allow”.",
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 720.dp)) {
        items.forEachIndexed { i, (itemStage, text) ->
            val done = stage.ordinal > itemStage.ordinal
            val current = stage == itemStage
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (done) "✓" else "${i + 1}.",
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        done -> MaterialTheme.colorScheme.secondary
                        current -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (current) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
