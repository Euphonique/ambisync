package app.ambisync.ui.color

import app.ambisync.tr
import androidx.compose.foundation.background
import app.ambisync.ui.LocalAutoFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import app.ambisync.core.color.ColorMode
import app.ambisync.core.color.ColorProfile
import app.ambisync.core.color.ColorSettings
import app.ambisync.data.ColorStore
import app.ambisync.sync.SyncController
import java.util.Locale
import kotlin.math.roundToInt

/** One adjustable value; left/right on the remote change it in [step]s. */
private class Setting(
    val title: String,
    val description: String,
    val min: Float,
    val max: Float,
    val step: Float,
    val get: (ColorSettings) -> Float,
    val set: (ColorSettings, Float) -> ColorSettings,
    val format: (Float) -> String,
)

private fun percent(v: Float) = "${(v * 100).roundToInt()} %"

private val settingsList = listOf(
    Setting(tr("Helligkeit", "Brightness"), tr("Gesamthelligkeit der Lampen", "Overall brightness of the lamps"), 0.1f, 1f, 0.05f, { it.brightness }, { s, v -> s.copy(brightness = v) }, ::percent),
    Setting(
        tr("Sättigung", "Saturation"), tr("Mehr Sättigung gleicht das blasse Bild von HDR-Inhalten aus (100 % = unverändert)", "More saturation compensates the pale capture of HDR content (100 % = unchanged)"),
        0.5f, 2f, 0.05f, { it.saturation }, { s, v -> s.copy(saturation = v) }, ::percent,
    ),
    Setting(
        tr("Glättung", "Smoothing"), tr("Wie weich die Lampen Farbwechseln folgen (0 = sofort)", "How smoothly the lamps follow colour changes (0 = instantly)"),
        0f, 600f, 20f, { it.smoothingMs }, { s, v -> s.copy(smoothingMs = v) }, { "${it.roundToInt()} ms" },
    ),
    Setting(
        tr("Mindesthelligkeit", "Minimum brightness"), tr("Lampen gehen bei dunklen Szenen nicht ganz aus", "Lamps never go fully dark in dark scenes"),
        0f, 0.3f, 0.01f, { it.minBrightness }, { s, v -> s.copy(minBrightness = v) }, ::percent,
    ),
    Setting(
        tr("Kontrast (Gamma)", "Contrast (gamma)"), tr("Höher = dunkle Töne dunkler, Licht ruhiger; 1,0 = neutral", "Higher = darker dark tones, calmer light; 1.0 = neutral"),
        0.6f, 2.2f, 0.1f, { it.gamma }, { s, v -> s.copy(gamma = v) }, { String.format(Locale.GERMANY, "%.1f", it) },
    ),
    Setting(
        tr("Bildrand je Lampe", "Edge area per lamp"), tr("Wie weit eine Lampe vom Rand ins Bild schaut", "How far a lamp looks into the picture from the edge"),
        0.05f, 0.4f, 0.05f, { it.edgeDepth }, { s, v -> s.copy(edgeDepth = v) }, ::percent,
    ),
)

fun ColorProfile.label(): String = when (this) {
    ColorProfile.Standard -> "Standard"
    ColorProfile.Hdr -> "HDR"
    ColorProfile.Calm -> tr("Ruhig", "Calm")
    ColorProfile.Game -> tr("Spiel", "Game")
}

private fun ColorProfile.explanation(): String = when (this) {
    ColorProfile.Standard -> tr("Für normale Videos und Filme (SDR).", "For regular videos and films (SDR).")
    ColorProfile.Hdr -> tr("Wird automatisch genutzt, sobald HDR10, HLG oder Dolby Vision läuft.", "Used automatically as soon as HDR10, HLG or Dolby Vision is playing.")
    ColorProfile.Calm -> tr("Gedimmt und träge – z. B. für Startbildschirm und Menüs.", "Dimmed and slow – e.g. for home screens and menus.")
    ColorProfile.Game -> tr("Ohne Glättung, schnellste Reaktion. Automatisch bei Spielkonsolen an HDMI (ohne Sync Box).", "No smoothing, fastest response. Used automatically for game consoles on HDMI (without Sync Box).")
}

private class AppEntry(val packageName: String, val label: String)

/** Options shared by all profiles: colour mode, scene cuts, static overlays. */
@Composable
private fun GeneralOptions(store: ColorStore) {
    var general by remember { mutableStateOf(store.loadGeneral()) }
    fun save(g: ColorStore.General) {
        general = g
        store.saveGeneral(g)
        SyncController.onGeneralEdited(g)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ListItem(
            selected = false,
            onClick = {
                save(general.copy(colorMode = if (general.colorMode == ColorMode.Average) ColorMode.Vivid else ColorMode.Average))
            },
            headlineContent = { Text(tr("Farbmodus", "Colour mode")) },
            supportingContent = {
                Text(
                    if (general.colorMode == ColorMode.Average) tr("Natürlich: Mittelwert des Bildrands", "Natural: average of the picture edge")
                    else tr("Kräftig: stärkster Farbton des Bildrands", "Vivid: strongest hue of the picture edge"),
                )
            },
            trailingContent = { Text(if (general.colorMode == ColorMode.Average) tr("Natürlich", "Natural") else tr("Kräftig", "Vivid")) },
        )
        ListItem(
            selected = false,
            onClick = { save(general.copy(sceneCuts = !general.sceneCuts)) },
            headlineContent = { Text(tr("Szenenwechsel erkennen", "Detect scene cuts")) },
            supportingContent = { Text(tr("Bei harten Schnitten springt das Licht sofort, sonst bleibt es weich", "On hard cuts the light jumps immediately, otherwise it stays smooth")) },
            trailingContent = { androidx.tv.material3.Switch(checked = general.sceneCuts, onCheckedChange = null) },
        )
        ListItem(
            selected = false,
            onClick = { save(general.copy(ignoreStaticOverlays = !general.ignoreStaticOverlays)) },
            headlineContent = { Text(tr("Logos ignorieren", "Ignore logos")) },
            supportingContent = { Text(tr("Senderlogos und Einblendungen, die stillstehen, färben die Lampen nicht", "Channel logos and static overlays do not tint the lamps")) },
            trailingContent = { androidx.tv.material3.Switch(checked = general.ignoreStaticOverlays, onCheckedChange = null) },
        )
    }
}

@Composable
fun ColorScreen(onCalibrate: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { ColorStore(context) }
    val activeProfile by SyncController.profile.collectAsState()
    val hdr by SyncController.hdr.collectAsState()
    var editing by remember { mutableStateOf(activeProfile) }
    var settings by remember(editing) { mutableStateOf(store.load(editing)) }
    var appVersion by remember { mutableStateOf(0) }
    val apps by androidx.compose.runtime.produceState(initialValue = emptyList<AppEntry>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadAppEntries(context) }
    }
    val colors by SyncController.colors.collectAsState()
    ColorContent(store, activeProfile, hdr, editing, { editing = it }, settings, { settings = it }, apps, appVersion, { appVersion++ }, colors, onCalibrate)
}

private fun loadAppEntries(context: android.content.Context): List<AppEntry> {
        val pm = context.packageManager
        val rules = app.ambisync.source.SourceRules(context)
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
        val launchable = pm.queryIntentActivities(intent, 0).map { it.activityInfo.applicationInfo }
        val home = rules.homePackages.mapNotNull { runCatching { pm.getApplicationInfo(it, 0) }.getOrNull() }
        return (home + launchable)
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { AppEntry(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
}

@Composable
private fun ColorContent(
    store: ColorStore,
    activeProfile: ColorProfile,
    hdr: app.ambisync.core.color.HdrMode,
    editing: ColorProfile,
    setEditing: (ColorProfile) -> Unit,
    settings: ColorSettings,
    setSettings: (ColorSettings) -> Unit,
    apps: List<AppEntry>,
    appVersion: Int,
    bumpApps: () -> Unit,
    colors: List<app.ambisync.core.color.ChannelColor>,
    onCalibrate: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }

    fun update(new: ColorSettings) {
        setSettings(new)
        store.save(editing, new)
        SyncController.onProfileEdited(editing, new) // applies live if this profile is active
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 48.dp, top = 40.dp, bottom = 16.dp),
    ) {
        Text(tr("Farbe", "Colour"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
tr("Jedes Profil hat eigene Werte. Mit ◀ ▶ einstellen – beim aktiven Profil siehst du die Wirkung sofort an den Lampen.", "Each profile has its own values. Adjust with ◀ ▶ – for the active profile you see the effect on the lamps right away."),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ColorProfile.entries.forEach { profile ->
                val title = profile.label() + if (profile == activeProfile) tr(" · aktiv", " · active") else ""
                val mod = if (profile == ColorProfile.entries.first()) Modifier.focusRequester(firstFocus) else Modifier
                if (profile == editing) {
                    androidx.tv.material3.Button(onClick = { setEditing(profile) }, modifier = mod) { Text(title) }
                } else {
                    OutlinedButton(onClick = { setEditing(profile) }, modifier = mod) { Text(title) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            editing.explanation() + if (hdr != app.ambisync.core.color.HdrMode.Sdr) tr(" Gerade läuft HDR.", " HDR is playing right now.") else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(settingsList, key = { it.title }) { item ->
                    SettingRow(
                        item = item,
                        value = item.get(settings),
                        onChange = { update(item.set(settings, it)) },
                        modifier = Modifier,
                    )
                }
                item(key = "general-header") {
                    Spacer(Modifier.height(20.dp))
                    Text(tr("Für alle Profile", "For all profiles"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(Modifier.height(4.dp))
                }
                item(key = "general") {
                    GeneralOptions(store)
                }
                item(key = "calibrate") {
                    Spacer(Modifier.height(8.dp))
                    ListItem(
                        selected = false,
                        onClick = onCalibrate,
                        headlineContent = { Text(tr("Lampen kalibrieren", "Calibrate lamps")) },
                        supportingContent = { Text(tr("Weißabgleich je Lampe mit Testfarben am Bildschirm", "White balance per lamp with test colours on screen")) },
                        trailingContent = { Text("▶") },
                    )
                }
                item(key = "reset") {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { store.reset(editing); update(editing.defaults()) }) {
                        Text(tr("„${editing.label()}“ zurücksetzen", "Reset “${editing.label()}”"))
                    }
                }
                item(key = "apps-header") {
                    Spacer(Modifier.height(24.dp))
                    Text(tr("Profil je App", "Profile per app"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr("Gilt ohne HDR. Mit OK zwischen „Standard“ und „Ruhig“ wechseln.", "Applies without HDR. Press OK to switch between “Standard” and “Calm”."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                items(apps, key = { it.packageName }) { app ->
                    appVersion.let { }
                    val current = store.appProfile(app.packageName)
                    ListItem(
                        selected = false,
                        onClick = {
                            val next = if (current == ColorProfile.Calm) ColorProfile.Standard else ColorProfile.Calm
                            store.setAppProfile(app.packageName, next)
                            bumpApps()
                        },
                        headlineContent = { Text(app.label) },
                        trailingContent = { Text(current.label()) },
                    )
                }
            }
            Column(Modifier.width(140.dp)) {
                Text(tr("Lampen jetzt", "Lamps now"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                if (colors.isEmpty()) {
                    Text(tr("Sync läuft gerade nicht", "Sync is not running"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    colors.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { c ->
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(c.color.r, c.color.g, c.color.b)),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingRow(item: Setting, value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    fun stepBy(dir: Int) {
        val next = (value + dir * item.step).coerceIn(item.min, item.max)
        // Round to the step grid to avoid float drift.
        onChange(((next - item.min) / item.step).roundToInt() * item.step + item.min)
    }
    ListItem(
        selected = false,
        onClick = { stepBy(+1) },
        headlineContent = { Text(item.title) },
        supportingContent = { Text(item.description) },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text("◀ ${item.format(value)} ▶")
                Spacer(Modifier.height(6.dp))
                ValueBar((value - item.min) / (item.max - item.min))
            }
        },
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> { stepBy(-1); true }
                Key.DirectionRight -> { stepBy(+1); true }
                else -> false
            }
        },
    )
}

@Composable
private fun ValueBar(fraction: Float) {
    Box(
        Modifier
            .width(120.dp)
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
