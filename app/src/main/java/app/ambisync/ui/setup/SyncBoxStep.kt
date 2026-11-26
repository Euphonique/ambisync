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
    data class Found(val box: BoxCandidate) : BoxUi
    data class WaitingForButton(val box: BoxCandidate, val secondsLeft: Int) : BoxUi
    data class Paired(val box: PairedSyncBox, val areaName: String?) : BoxUi
    data class Failed(val message: String, val box: BoxCandidate?) : BoxUi
}

/** Optional Sync Box pairing; same flow as the bridge: search → start pairing → hold button → done. */
@Composable
fun SyncBoxStep() {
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
            val found = discoverMdns(context, "_huesync._tcp")
            val box = withContext(Dispatchers.IO) {
                found.firstNotNullOfOrNull { s -> runCatching { SyncBoxClient(s.ip).let { BoxCandidate(it, it.info()) } }.getOrNull() }
            }
            ui = if (box == null) BoxUi.NotFound else BoxUi.Found(box)
        }
    }

    fun pair(box: BoxCandidate) {
        job?.cancel()
        job = scope.launch {
            val secret = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
            for (left in PAIRING_SECONDS downTo 1) {
                ui = BoxUi.WaitingForButton(box, left)
                val result = withContext(Dispatchers.IO) {
                    runCatching { box.client.register(secret, Build.MODEL) }.getOrElse { RegisterResult.Error(it.message ?: tr("Netzwerkfehler", "Network error")) }
                }
                when (result) {
                    is RegisterResult.Success -> {
                        val paired = PairedSyncBox(box.info.id, box.client.ip, box.info.name, box.client.certSha256 ?: "", result.accessToken)
                        store.save(paired)
                        val area = withContext(Dispatchers.IO) { runCatching { paired.client().hueAreaName() }.getOrNull() }
                        ui = BoxUi.Paired(paired, area)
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
    LaunchedEffect(ui::class) { if (autoFocus) runCatching { actionFocus.requestFocus() } }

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
            is BoxUi.Found -> {
                // Neutral colour on purpose: found is not paired yet.
                StatusLine(tr("Gefunden: ${s.box.info.name} · ${s.box.client.ip} – noch nicht gekoppelt", "Found: ${s.box.info.name} · ${s.box.client.ip} – not paired yet"))
                StatusLine(tr("Wähle „Kopplung starten“ und halte dann die Taste an der Box gedrückt.", "Choose “Start pairing”, then hold the button on the box."))
                tr("Kopplung starten", "Start pairing") to { pair(s.box) }
            }
            is BoxUi.WaitingForButton -> {
                StatusLine(
                    tr("Jetzt die Taste an der Sync Box gedrückt halten, bis die LED grün blinkt (ca. 3 s) … noch ${s.secondsLeft} s", "Now hold the button on the Sync Box until the LED blinks green (about 3 s) … ${s.secondsLeft} s left"),
                    ok = true,
                )
                tr("Abbrechen", "Cancel") to { job?.cancel(); ui = BoxUi.Found(s.box) }
            }
            is BoxUi.Paired -> {
                StatusLine(tr("✓ Verbunden mit „${s.box.name}“ (${s.box.ip})", "✓ Connected to “${s.box.name}” (${s.box.ip})"), ok = true)
                s.areaName?.let {
                    StatusLine(tr("Die Sync Box nutzt den Entertainment-Bereich „$it“. AmbiSync übergibt bei HDMI an die Box.", "The Sync Box uses the entertainment area “$it”. AmbiSync hands HDMI over to the box."))
                }
                tr("Entkoppeln", "Unpair") to { store.clear(); search() }
            }
            is BoxUi.Failed -> {
                StatusLine(s.message, error = true)
                tr("Erneut versuchen", "Try again") to { if (s.box != null) ui = BoxUi.Found(s.box) else search() }
            }
        }
        if (action != null) {
            Button(onClick = action.second, modifier = Modifier.focusRequester(actionFocus)) { Text(action.first) }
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
