package app.ambisync.ui.sources

import android.content.Intent
import app.ambisync.ui.LocalAutoFocus
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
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
fun SourcesList(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val rules = remember { SourceRules(context) }
    val hasSyncBox = remember { SyncBoxStore(context).isPaired() }
    // Labels and icons of all apps are slow to load: do it in the background.
    val apps by produceState(initialValue = emptyList<AppEntry>()) {
        value = withContext(Dispatchers.IO) { loadApps(context, rules) }
    }
    // Bump to recompose after a toggle (rules live in SharedPreferences).
    var version by remember { mutableStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (autoFocus) runCatching { firstFocus.requestFocus() }
    }
    SourcesListContent(modifier, rules, hasSyncBox, apps, version, { version++ }, firstFocus)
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
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "hdmi") {
            version.let { }
            Toggle(
                title = "HDMI-Eingänge",
                subtitle = if (hasSyncBox && rules.useSyncBox) "über die Sync Box" else "AmbiSync nimmt das Bild selbst auf",
                checked = rules.hdmiEnabled,
                onToggle = { rules.hdmiEnabled = !rules.hdmiEnabled; bump() },
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
        if (hasSyncBox) item(key = "syncbox") {
            version.let { }
            Toggle(
                title = "Sync Box für HDMI nutzen",
                subtitle = "Aus: AmbiSync synct auch HDMI selbst",
                checked = rules.useSyncBox,
                onToggle = { rules.useSyncBox = !rules.useSyncBox; bump() },
            )
        }
        item(key = "home") {
            version.let { }
            Toggle(
                title = "Startbildschirm",
                subtitle = "Launcher, z. B. Google TV oder Projectivy",
                checked = rules.homeEnabled,
                onToggle = { rules.homeEnabled = !rules.homeEnabled; bump() },
            )
        }
        item(key = "tuner") {
            version.let { }
            Toggle(
                title = "TV-Programm",
                subtitle = "Antenne, Kabel, Satellit",
                checked = rules.tunerEnabled,
                onToggle = { rules.tunerEnabled = !rules.tunerEnabled; bump() },
            )
        }
        items(apps, key = { it.packageName }) { app ->
            version.let { }
            Toggle(
                title = app.label,
                subtitle = if (app.packageName in rules.defaultOff) "System – standardmäßig aus" else null,
                checked = rules.isAppEnabled(app.packageName),
                onToggle = { rules.setAppEnabled(app.packageName, !rules.isAppEnabled(app.packageName)); bump() },
                icon = app.icon,
            )
        }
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
