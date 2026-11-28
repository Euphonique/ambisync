package app.ambisync.ui.sources

import app.ambisync.tr
import app.ambisync.ui.color.label
import app.ambisync.core.color.ColorProfile
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import app.ambisync.ui.scrollbar
import android.content.Intent
import app.ambisync.ui.LocalAutoFocus
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.ListItem
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import app.ambisync.source.SourceRules
import app.ambisync.syncbox.SyncBoxStore

private class AppEntry(val packageName: String, val label: String, val icon: ImageBitmap?)

/** Toggle list: HDMI, TV broadcast and every launchable TV app. */
@Composable
fun SourcesList(
    modifier: Modifier = Modifier,
    /** The setup wizard shows only inputs, home screen and live TV; apps are configured later. */
    showApps: Boolean = true,
) {
    val context = LocalContext.current
    val rules = remember { SourceRules(context) }
    val hasSyncBox = remember { SyncBoxStore(context).isPaired() }
    // Labels and icons of all apps are slow to load: do it in the background.
    val apps by produceState(initialValue = emptyList<AppEntry>()) {
        if (showApps) value = withContext(Dispatchers.IO) { loadApps(context, rules) }
    }
    // Bump to recompose after a toggle (rules live in SharedPreferences).
    var version by remember { mutableStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalCompactRows provides !showApps) {
        SourcesListContent(modifier, rules, hasSyncBox, if (showApps) apps else emptyList(), version, { version++ }, firstFocus)
    }
}

private fun loadApps(context: android.content.Context, rules: SourceRules): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName && it.packageName !in rules.homePackages }
            .map { info ->
                val icon: Drawable? = runCatching { pm.getApplicationIcon(info) }.getOrNull()
                AppEntry(info.packageName, pm.getApplicationLabel(info).toString(), icon?.toBitmap(64, 64)?.asImageBitmap())
            }
            .sortedBy { it.label.lowercase() }
}

@Composable
private fun SourcesListContent(
    modifier: Modifier,
    rules: SourceRules,
    hasSyncBox: Boolean,
    apps: List<AppEntry>,
    version: Int,
    bump: () -> Unit,
    firstFocus: FocusRequester,
) {
    val context = LocalContext.current
    val colors = remember { app.ambisync.data.ColorStore(context) }
    val hdmiInputs = remember { rules.games.hdmiInputs() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(
        modifier.scrollbar(listState, androidx.tv.material3.MaterialTheme.colorScheme.onSurfaceVariant).padding(end = 14.dp),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(if (LocalCompactRows.current) 2.dp else 4.dp),
        contentPadding = PaddingValues(bottom = if (LocalCompactRows.current) 0.dp else 24.dp),
    ) {
        items(hdmiInputs, key = { "hdmi-" + it.id }) { input ->
            version.let { }
            // "Sync Box" only exists while a box is paired; without one such a port behaves (and shows) as automatic.
            val setting = rules.hdmiSetting(input.id).let { if (it == SourceRules.HDMI_SYNC_BOX && !hasSyncBox) SourceRules.HDMI_AUTO else it }
            val options = listOf(SourceRules.HDMI_OFF) +
                (if (hasSyncBox) listOf(SourceRules.HDMI_SYNC_BOX) else emptyList()) +
                SourceRules.HDMI_AUTO + ColorProfile.entries.map { it.name }
            val viaBox = hasSyncBox && setting == SourceRules.HDMI_SYNC_BOX
            Stepper(
                title = input.label,
                subtitle = when {
                    viaBox -> tr("Die Sync Box übernimmt das Licht", "The Sync Box drives the lights")
                    setting == SourceRules.HDMI_AUTO -> if (rules.games.isGame(input.id)) tr("Konsole erkannt → Spiel", "console detected → Game") else tr("keine Konsole erkannt → Standard", "no console detected → Standard")
                    else -> null
                },
                value = when (setting) {
                    SourceRules.HDMI_OFF -> tr("Aus", "Off")
                    SourceRules.HDMI_AUTO -> tr("Automatisch", "Automatic")
                    SourceRules.HDMI_SYNC_BOX -> "Sync Box"
                    else -> runCatching { ColorProfile.valueOf(setting).label() }.getOrDefault(setting)
                },
                onStep = { d ->
                    val i = options.indexOf(setting).coerceAtLeast(0)
                    rules.setHdmiSetting(input.id, options[(i + d + options.size) % options.size])
                    bump()
                },
                modifier = if (input == hdmiInputs.first()) Modifier.focusRequester(firstFocus) else Modifier,
            )
        }
        item(key = "home") {
            version.let { }
            ProfileStepper(
                modifier = if (hdmiInputs.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier,
                title = tr("Startbildschirm", "Home screen"),
                subtitle = tr("Launcher, z. B. Google TV oder Projectivy", "Launchers, e.g. Google TV or Projectivy"),
                value = if (rules.homeEnabled) colors.homeProfile else null,
                onChange = { p ->
                    rules.homeEnabled = p != null
                    if (p != null) colors.homeProfile = p
                    bump()
                },
            )
        }
        item(key = "tuner") {
            version.let { }
            ProfileStepper(
                title = tr("TV-Programm", "Live TV"),
                subtitle = tr("Antenne, Kabel, Satellit", "Antenna, cable, satellite"),
                value = if (rules.tunerEnabled) colors.tunerProfile else null,
                onChange = { p ->
                    rules.tunerEnabled = p != null
                    if (p != null) colors.tunerProfile = p
                    bump()
                },
            )
        }
        items(apps, key = { it.packageName }) { app ->
            version.let { }
            ProfileStepper(
                title = app.label,
                subtitle = if (app.packageName in rules.defaultOff) tr("System – standardmäßig aus", "System – off by default") else null,
                value = if (rules.isAppEnabled(app.packageName)) colors.appProfile(app.packageName) else null,
                onChange = { p ->
                    rules.setAppEnabled(app.packageName, p != null)
                    if (p != null) colors.setAppProfile(app.packageName, p)
                    bump()
                },
                icon = app.icon,
            )
        }
    }
}

/** "Aus" or a colour profile, chosen with ◀ ▶ (OK steps forward). */
@Composable
private fun ProfileStepper(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String?,
    value: ColorProfile?,
    onChange: (ColorProfile?) -> Unit,
    icon: ImageBitmap? = null,
) {
    val options = listOf<ColorProfile?>(null) + ColorProfile.entries
    Stepper(
        title = title,
        subtitle = subtitle,
        value = value?.label() ?: tr("Aus", "Off"),
        onStep = { d -> onChange(options[(options.indexOf(value) + d + options.size) % options.size]) },
        modifier = modifier,
        icon = icon,
    )
}

/** Wizard: dense one-line rows without subtitles, so the list fits without scrolling. */
private val LocalCompactRows = androidx.compose.runtime.compositionLocalOf { false }

@Composable
private fun Stepper(
    title: String,
    subtitle: String?,
    value: String,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageBitmap? = null,
) {
    if (LocalCompactRows.current) {
        androidx.tv.material3.DenseListItem(
            selected = false,
            onClick = { onStep(+1) },
            headlineContent = { Text(title) },
            trailingContent = { Text("◀ $value ▶") },
            modifier = modifier.stepKeys(onStep),
        )
        return
    }
    ListItem(
        selected = false,
        onClick = { onStep(+1) },
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = icon?.let { { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) } },
        trailingContent = { Text("◀ $value ▶") },
        modifier = modifier.stepKeys(onStep),
    )
}

private fun Modifier.stepKeys(onStep: (Int) -> Unit) = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (e.key) {
        Key.DirectionLeft -> { onStep(-1); true }
        Key.DirectionRight -> { onStep(+1); true }
        else -> false
    }
}

@Composable
private fun Toggle(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageBitmap? = null,
) {
    ListItem(
        selected = false,
        onClick = onToggle,
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = icon?.let { { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = modifier,
    )
}
