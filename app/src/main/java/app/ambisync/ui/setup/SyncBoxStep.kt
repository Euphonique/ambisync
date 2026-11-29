package app.ambisync.ui.setup

import app.ambisync.tr
import android.os.Build
import app.ambisync.ui.LocalAutoFocus
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.ambisync.net.discoverMdns
import app.ambisync.syncbox.PairedSyncBox
import app.ambisync.syncbox.RegisterResult
import app.ambisync.syncbox.SyncBoxClient
import app.ambisync.syncbox.SyncBoxInfo
import app.ambisync.syncbox.SyncBoxStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom

private const val PAIRING_SECONDS = 30

private class BoxCandidate(val client: SyncBoxClient, val info: SyncBoxInfo)

private sealed interface BoxUi {
    data object Searching : BoxUi
    data object NotFound : BoxUi
    data class Checking(val ip: String) : BoxUi
    /** [all]: every box found (more than one: the user picks the one at this TV). */
    data class Found(val box: BoxCandidate, val all: List<BoxCandidate> = listOf(box)) : BoxUi
    data class WaitingForButton(val box: BoxCandidate, val secondsLeft: Int, val all: List<BoxCandidate>) : BoxUi
    data class Paired(val box: PairedSyncBox, val areaName: String?) : BoxUi
    data class Failed(val message: String, val box: BoxCandidate?) : BoxUi
}

/** Optional Sync Box pairing; same flow as the bridge: search → start pairing → hold button → done. */
@Composable
fun SyncBoxStep(
    /** Called after a successful pairing (the wizard then moves the focus to "Weiter"). */
    onPaired: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val store = remember { SyncBoxStore(context) }
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<BoxUi>(store.load()?.let { BoxUi.Paired(it, null) } ?: BoxUi.Searching) }
    var job by remember { mutableStateOf<Job?>(null) }
    val actionFocus = remember { FocusRequester() }

    fun search() {
        job?.cancel()
        ui = BoxUi.Searching
        job = scope.launch {
            val found = discoverMdns(context, "_huesync._tcp").map { it.ip }
            val boxes = withContext(Dispatchers.IO) {
                fun probe(ips: List<String>) = ips.distinct().mapNotNull { ip -> runCatching { SyncBoxClient(ip).let { BoxCandidate(it, it.info()) } }.getOrNull() }
                // mDNS blocked (some routers): try every address of the own network.
                probe(found).ifEmpty { probe(app.ambisync.net.SubnetScan.openHosts(443)) }.distinctBy { it.info.id }
            }
            ui = if (boxes.isEmpty()) BoxUi.NotFound else BoxUi.Found(boxes.first(), boxes)
        }
    }

    fun checkIp(ip: String) {
        job?.cancel()
        ui = BoxUi.Checking(ip)
        job = scope.launch {
            val box = withContext(Dispatchers.IO) { runCatching { SyncBoxClient(ip).let { BoxCandidate(it, it.info()) } }.getOrNull() }
            ui = if (box != null) BoxUi.Found(box) else BoxUi.Failed(tr("Unter $ip antwortet keine Sync Box.", "No Sync Box answers at $ip."), null)
        }
    }

    fun pair(box: BoxCandidate, all: List<BoxCandidate>) {
        job?.cancel()
        job = scope.launch {
            val secret = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
            for (left in PAIRING_SECONDS downTo 1) {
                ui = BoxUi.WaitingForButton(box, left, all)
                val result = withContext(Dispatchers.IO) {
                    runCatching { box.client.register(secret, Build.MODEL) }.getOrElse { RegisterResult.Error(it.message ?: tr("Netzwerkfehler", "Network error")) }
                }
                when (result) {
                    is RegisterResult.Success -> {
                        val paired = PairedSyncBox(box.info.id, box.client.ip, box.info.name, box.client.certSha256 ?: "", result.accessToken)
                        store.save(paired)
                        val area = withContext(Dispatchers.IO) { runCatching { paired.client().hueAreaName() }.getOrNull() }
                        ui = BoxUi.Paired(paired, area)
                        onPaired?.invoke()
                        return@launch
                    }
                    is RegisterResult.Error -> {
                        ui = BoxUi.Failed(result.message, box)
                        return@launch
                    }
                    RegisterResult.WaitingForButton -> delay(1_000)
                }
            }
            ui = BoxUi.Failed(tr("Die Taste wurde nicht rechtzeitig gedrückt gehalten.", "The button was not held in time."), box)
        }
    }

    LaunchedEffect(Unit) {
        val paired = (ui as? BoxUi.Paired)?.box
        if (paired == null) {
            search()
        } else {
            val area = withContext(Dispatchers.IO) { runCatching { paired.client().hueAreaName() }.getOrNull() }
            ui = BoxUi.Paired(paired, area)
        }
    }
    val autoFocus = LocalAutoFocus.current
    // In the wizard, "Weiter" takes the focus after pairing, not "Entkoppeln" (one OK too many would unpair).
    LaunchedEffect(ui::class) { if (autoFocus && !(ui is BoxUi.Paired && onPaired != null)) runCatching { actionFocus.requestFocus() } }
    // Unpairing needs a second OK within a few seconds.
    var confirmUnpair by remember { mutableStateOf(false) }
    LaunchedEffect(confirmUnpair) { if (confirmUnpair) { delay(4_000); confirmUnpair = false } }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.widthIn(max = 680.dp)) {
        // One action button for all states, always at the same place in the tree: when its label
        // changes (e.g. "Kopplung starten" -> "Abbrechen") it keeps the focus. Separate buttons
        // per state lose the focus, which made the page jump away and cancel the pairing.
        val action: Pair<String, () -> Unit>? = when (val s = ui) {
            BoxUi.Searching -> {
                StatusLine(tr("Suche nach Hue Sync Box …", "Searching for Hue Sync Box …"))
                null
            }
            BoxUi.NotFound -> {
                StatusLine(tr("Keine Sync Box gefunden. Ohne Sync Box synct AmbiSync HDMI selbst.", "No Sync Box found. Without a Sync Box, AmbiSync syncs HDMI itself."))
                tr("Erneut suchen", "Search again") to { search() }
            }
            is BoxUi.Checking -> {
                StatusLine(tr("Prüfe ${s.ip} …", "Checking ${s.ip} …"))
                null
            }
            is BoxUi.Found -> {
                if (s.all.size > 1) {
                    StatusLine(tr("${s.all.size} Sync Boxen gefunden – bitte die an diesem Fernseher wählen:", "${s.all.size} Sync Boxes found – please choose the one at this TV:"))
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        s.all.forEach { c ->
                            val label = "${c.info.name} · ${c.client.ip}"
                            val select = { ui = s.copy(box = c) }
                            if (c === s.box) Button(onClick = select) { Text(label) } else OutlinedButton(onClick = select) { Text(label) }
                        }
                    }
                } else {
                    // Neutral colour on purpose: found is not paired yet.
                    StatusLine(tr("Gefunden: ${s.box.info.name} · ${s.box.client.ip} – noch nicht gekoppelt", "Found: ${s.box.info.name} · ${s.box.client.ip} – not paired yet"))
                }
                StatusLine(tr("Wähle „Kopplung starten“ und halte dann die Taste an der Box gedrückt.", "Choose “Start pairing”, then hold the button on the box."))
                tr("Kopplung starten", "Start pairing") to { pair(s.box, s.all) }
            }
            is BoxUi.WaitingForButton -> {
                StatusLine(
                    tr("Jetzt die Taste an der Sync Box gedrückt halten, bis die LED grün blinkt (ca. 3 s) … noch ${s.secondsLeft} s", "Now hold the button on the Sync Box until the LED blinks green (about 3 s) … ${s.secondsLeft} s left"),
                    ok = true,
                )
                tr("Abbrechen", "Cancel") to { job?.cancel(); ui = BoxUi.Found(s.box, s.all) }
            }
            is BoxUi.Paired -> {
                StatusLine(tr("✓ Verbunden mit „${s.box.name}“ (${s.box.ip})", "✓ Connected to “${s.box.name}” (${s.box.ip})"), ok = true)
                s.areaName?.let {
                    StatusLine(tr("Die Sync Box nutzt den Entertainment-Bereich „$it“. AmbiSync übergibt bei HDMI an die Box.", "The Sync Box uses the entertainment area “$it”. AmbiSync hands HDMI over to the box."))
                }
                if (confirmUnpair) tr("Wirklich entkoppeln? OK drücken", "Really unpair? Press OK") to { confirmUnpair = false; store.clear(); search() }
                else tr("Entkoppeln", "Unpair") to { confirmUnpair = true }
            }
            is BoxUi.Failed -> {
                StatusLine(s.message, error = true)
                tr("Erneut versuchen", "Try again") to { if (s.box != null) ui = BoxUi.Found(s.box) else search() }
            }
        }
        if (action != null) {
            Button(onClick = action.second, modifier = Modifier.focusRequester(actionFocus)) { Text(action.first) }
        }
        val paired = (ui as? BoxUi.Paired)?.box
        if (paired != null && onPaired == null) {
            ManualIp(
                tr("IP-Adresse der Sync Box geändert? Neue Adresse eingeben – ohne neue Kopplung:", "Sync Box IP address changed? Enter the new address – no new pairing needed:"),
                button = tr("IP ändern", "Change IP"),
            ) { ip ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { SyncBoxClient(ip, paired.certSha256.ifEmpty { null }).info().id == paired.id }.getOrDefault(false)
                    }
                    if (ok) {
                        val moved = paired.copy(ip = ip).also { store.save(it) }
                        ui = BoxUi.Paired(moved, (ui as? BoxUi.Paired)?.areaName)
                    } else {
                        ui = BoxUi.Failed(tr("Unter $ip antwortet nicht die gekoppelte Sync Box „${paired.name}“.", "The paired Sync Box “${paired.name}” does not answer at $ip."), null)
                        delay(4_000)
                        ui = BoxUi.Paired(paired, null)
                    }
                }
            }
        }
        if ((ui is BoxUi.NotFound || (ui as? BoxUi.Failed)?.box == null && ui is BoxUi.Failed) && store.load() == null) {
            ManualIp(
                tr("Oder die IP-Adresse der Sync Box eingeben (Hue-Sync-App → Einstellungen → Gerät):", "Or enter the Sync Box's IP address (Hue Sync app → Settings → Device):"),
            ) { checkIp(it) }
        }
    }
}

@Composable
internal fun StatusLine(text: String, ok: Boolean = false, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = when {
            error -> MaterialTheme.colorScheme.error
            ok -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}
