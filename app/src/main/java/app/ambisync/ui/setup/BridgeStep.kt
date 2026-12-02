package app.ambisync.ui.setup

import app.ambisync.tr
import android.os.Build
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.hue.BridgeDiscovery
import app.ambisync.hue.BridgeInfo
import app.ambisync.hue.HueBridgeClient
import app.ambisync.hue.HueStore
import app.ambisync.hue.PairResult
import app.ambisync.hue.PairedBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAIRING_SECONDS = 30

private class Candidate(val client: HueBridgeClient, val info: BridgeInfo)

private sealed interface BridgeUi {
    data object Searching : BridgeUi
    data object NotFound : BridgeUi
    data class Checking(val ip: String) : BridgeUi
    data class Found(val candidates: List<Candidate>, val selected: Int = 0) : BridgeUi
    data class WaitingForLink(val candidate: Candidate, val secondsLeft: Int, val others: List<Candidate>) : BridgeUi
    data class Paired(val bridge: PairedBridge) : BridgeUi
    data class Failed(val message: String, val candidates: List<Candidate>) : BridgeUi
}

/**
 * Bridge setup: search automatically, let the user start pairing explicitly (so they know when to
 * press the link button), then show the result.
 */
@Composable
fun BridgeStep(onPairedChanged: (Boolean) -> Unit, inWizard: Boolean = false) {
    val context = LocalContext.current
    val store = remember { HueStore(context) }
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<BridgeUi>(store.load()?.let { BridgeUi.Paired(it) } ?: BridgeUi.Searching) }
    var job by remember { mutableStateOf<Job?>(null) }
    val actionFocus = remember { FocusRequester() }

    fun search() {
        job?.cancel()
        onPairedChanged(false)
        ui = BridgeUi.Searching
        job = scope.launch {
            val found = BridgeDiscovery(context).discover()
            // Ask each candidate for its name; this also verifies it is a bridge.
            val candidates = withContext(Dispatchers.IO) {
                found.mapNotNull { d ->
                    runCatching { HueBridgeClient(d.ip).let { Candidate(it, it.info()) } }.getOrNull()
                }
            }
            ui = if (candidates.isEmpty()) BridgeUi.NotFound else BridgeUi.Found(candidates)
        }
    }

    fun pair(candidate: Candidate, others: List<Candidate>) {
        job?.cancel()
        job = scope.launch {
            val deviceType = "ambisync#" + Build.MODEL.replace(Regex("[^A-Za-z0-9 _-]"), "").take(19)
            for (left in PAIRING_SECONDS downTo 1) {
                ui = BridgeUi.WaitingForLink(candidate, left, others)
                val result = withContext(Dispatchers.IO) {
                    runCatching { candidate.client.pair(deviceType) }.getOrElse { PairResult.Error(it.message ?: tr("Netzwerkfehler", "Network error")) }
                }
                when (result) {
                    is PairResult.Success -> {
                        val bridge = PairedBridge(
                            id = candidate.info.id,
                            ip = candidate.client.ip,
                            name = candidate.info.name,
                            certSha256 = candidate.client.certSha256 ?: "",
                            appKey = result.appKey,
                            clientKey = result.clientKey,
                        )
                        store.save(bridge)
                        ui = BridgeUi.Paired(bridge)
                        onPairedChanged(true)
                        return@launch
                    }
                    is PairResult.Error -> {
                        ui = BridgeUi.Failed(result.message, others)
                        return@launch
                    }
                    PairResult.LinkButtonNotPressed -> delay(1_000)
                }
            }
            ui = BridgeUi.Failed(tr("Die Link-Taste wurde nicht rechtzeitig gedrückt.", "The link button was not pressed in time."), others)
        }
    }

    fun checkIp(ip: String) {
        job?.cancel()
        ui = BridgeUi.Checking(ip)
        job = scope.launch {
            val candidate = withContext(Dispatchers.IO) { runCatching { HueBridgeClient(ip).let { Candidate(it, it.info()) } }.getOrNull() }
            ui = if (candidate != null) BridgeUi.Found(listOf(candidate))
            else BridgeUi.Failed(tr("Unter $ip antwortet keine Hue Bridge.", "No Hue Bridge answers at $ip."), emptyList())
        }
    }

    LaunchedEffect(Unit) {
        if (ui is BridgeUi.Paired) onPairedChanged(true) else search()
    }
    val autoFocus = LocalAutoFocus.current
    // In the wizard the "Weiter" button takes the focus once paired (onPairedChanged(true) enables it);
    // focusing "Neu koppeln" there would make one OK too many start a new pairing.
    LaunchedEffect(ui::class) { if (autoFocus && !(ui is BridgeUi.Paired && inWizard)) runCatching { actionFocus.requestFocus() } }
    var confirmRepair by remember { mutableStateOf(false) }
    LaunchedEffect(confirmRepair) { if (confirmRepair) { delay(4_000); confirmRepair = false } }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.widthIn(max = 680.dp)) {
        // One action button for all states at a fixed place in the tree, so it keeps the focus
        // when its label changes (see SyncBoxStep for the reason).
        val action: Pair<String, () -> Unit>? = when (val s = ui) {
            BridgeUi.Searching -> {
                Status(tr("Suche nach Hue Bridges im Netzwerk …", "Searching for Hue Bridges in the network …"))
                null
            }

            BridgeUi.NotFound -> {
                Status(tr("Keine Hue Bridge gefunden. Ist der Fernseher im selben Netzwerk wie die Bridge?", "No Hue Bridge found. Is the TV in the same network as the bridge?"), error = true)
                tr("Erneut suchen", "Search again") to { search() }
            }

            is BridgeUi.Checking -> {
                Status(tr("Prüfe ${s.ip} …", "Checking ${s.ip} …"))
                null
            }

            is BridgeUi.Found -> {
                val selected = s.candidates[s.selected]
                if (s.candidates.size == 1) {
                    // Neutral colour on purpose: found is not paired yet.
                    Status(tr("Gefunden: ${selected.label()} – noch nicht gekoppelt", "Found: ${selected.label()} – not paired yet"))
                } else {
                    Status(tr("${s.candidates.size} Bridges gefunden – bitte auswählen:", "${s.candidates.size} bridges found – please choose:"))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        s.candidates.forEachIndexed { i, c ->
                            val select = { ui = s.copy(selected = i) }
                            if (i == s.selected) Button(onClick = select) { Text(c.label()) }
                            else OutlinedButton(onClick = select) { Text(c.label()) }
                        }
                    }
                }
                tr("Kopplung starten", "Start pairing") to { pair(selected, s.candidates) }
            }

            is BridgeUi.WaitingForLink -> {
                Status(
                    tr("Jetzt die runde Link-Taste oben auf der Bridge „${s.candidate.info.name}“ drücken … ", "Now press the round link button on top of the bridge “${s.candidate.info.name}” … ") +
                        tr("noch ${s.secondsLeft} s", "${s.secondsLeft} s left"),
                    ok = true,
                )
                tr("Abbrechen", "Cancel") to { job?.cancel(); ui = BridgeUi.Found(s.others, s.others.indexOf(s.candidate).coerceAtLeast(0)) }
            }

            is BridgeUi.Paired -> {
                Status(tr("✓ Verbunden mit „${s.bridge.name}“ (${s.bridge.ip})", "✓ Connected to “${s.bridge.name}” (${s.bridge.ip})"), ok = true)
                if (confirmRepair) tr("Wirklich neu koppeln? OK drücken", "Really pair again? Press OK") to { confirmRepair = false; store.clear(); search() }
                else tr("Neu koppeln", "Pair again") to { confirmRepair = true }
            }

            is BridgeUi.Failed -> {
                Status(s.message, error = true)
                tr("Erneut versuchen", "Try again") to { if (s.candidates.isEmpty()) search() else ui = BridgeUi.Found(s.candidates) }
            }
        }
        if (action != null) {
            Button(onClick = action.second, modifier = Modifier.focusRequester(actionFocus)) { Text(action.first) }
        }
        val paired = (ui as? BridgeUi.Paired)?.bridge
        if (paired != null && !inWizard) {
            ManualIp(
                tr("IP-Adresse der Bridge geändert? Neue Adresse eingeben – ohne neue Kopplung:", "Bridge IP address changed? Enter the new address – no new pairing needed:"),
                button = tr("IP ändern", "Change IP"),
            ) { ip ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { HueBridgeClient(ip, paired.certSha256.ifEmpty { null }, paired.id).info().id == paired.id }.getOrDefault(false)
                    }
                    ui = if (ok) BridgeUi.Paired(paired.copy(ip = ip).also { store.save(it) })
                    else BridgeUi.Failed(tr("Unter $ip antwortet nicht die gekoppelte Bridge „${paired.name}“.", "The paired bridge “${paired.name}” does not answer at $ip."), emptyList())
                    if (!ok) { delay(4_000); ui = BridgeUi.Paired(paired) }
                }
            }
        }
        if (ui is BridgeUi.NotFound || (ui as? BridgeUi.Failed)?.candidates?.isEmpty() == true && store.load() == null) {
            ManualIp(
                tr("Oder die IP-Adresse der Bridge eingeben (Hue-App → Einstellungen → Bridges → ⓘ):", "Or enter the bridge's IP address (Hue app → Settings → Bridges → ⓘ):"),
            ) { checkIp(it) }
        }
    }
}

private fun Candidate.label() = "${info.name} · ${client.ip}"

@Composable
private fun Status(text: String, ok: Boolean = false, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = when {
            error -> MaterialTheme.colorScheme.error
            ok -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
    Spacer(Modifier.height(0.dp))
}
