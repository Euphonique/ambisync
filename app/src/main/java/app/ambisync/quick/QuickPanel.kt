package app.ambisync.quick

import app.ambisync.tr
import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.util.Log
import app.ambisync.syncbox.SyncBoxClient
import app.ambisync.syncbox.SyncBoxStore
import kotlin.concurrent.thread
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.ambisync.core.color.ColorProfile
import app.ambisync.core.color.ColorSettings
import app.ambisync.core.orchestrator.Override
import app.ambisync.core.orchestrator.Source
import app.ambisync.data.ColorStore
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import app.ambisync.ui.color.label
import app.ambisync.service.SyncService
import app.ambisync.sync.LightState
import app.ambisync.sync.SyncController
import app.ambisync.ui.theme.AmbiSyncTheme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Quick settings that slide in from the right over any app (also during playback).
 * Shown in an accessibility overlay window that never takes focus: the accessibility service
 * forwards the remote keys to [onKey] while the panel is visible.
 */
class QuickPanel(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hide() }

    private var view: ComposeView? = null
    private var lifecycle: OverlayLifecycleOwner? = null
    private val visible = mutableStateOf(false)
    private val selected = mutableIntStateOf(0)
    private val color = mutableStateOf(ColorSettings())
    private val boxBrightness = mutableStateOf<Int?>(null)
    private val boxIntensity = mutableStateOf<String?>(null)

    val isShowing: Boolean get() = view != null && visible.value

    /** While HDMI runs through the Sync Box, the panel controls the box instead of AmbiSync's colours. */
    private val boxRows = listOf(Row.Mode, Row.BoxBrightness, Row.BoxIntensity)

    private fun currentRows(): List<Row> = rowsFor(SyncController.state.value, capturePlugins.value)

    /** The capture row only appears when a capture plugin is installed. */
    private fun rowsFor(state: LightState, plugins: List<app.ambisync.plugin.FrameSourcePlugins.Plugin>): List<Row> =
        if (state is LightState.SyncBox) boxRows else colorRows.filter { it != Row.Capture || plugins.isNotEmpty() }

    private val colorRows = listOf(
        Row.Mode,
        Row.Area,
        Row.Profile,
        Row.Capture,
        Row.Number(tr("Helligkeit", "Brightness"), 0.1f, 1f, 0.05f, { it.brightness }, { s, v -> s.copy(brightness = v) }, ::percent),
        Row.Number(tr("Farbintensität", "Colour intensity"), 0.5f, 2f, 0.05f, { it.saturation }, { s, v -> s.copy(saturation = v) }, ::percent),
        Row.Number(tr("Reaktion", "Response"), 0f, 600f, 20f, { it.smoothingMs }, { s, v -> s.copy(smoothingMs = v) }, { "${it.roundToInt()} ms" }),
        Row.Number(tr("Kontrast", "Contrast"), 0.6f, 2.2f, 0.1f, { it.gamma }, { s, v -> s.copy(gamma = v) }, { String.format(Locale.GERMANY, "%.1f", it) }),
    )

    /**
     * Composes the panel once invisibly and removes it again, so the first real opening does not
     * pay for loading Compose (1–2 s on TV SoCs). No window stays attached afterwards: a permanent
     * overlay layer could interfere with video (HDR / Dolby Vision) composition.
     */
    fun prewarm() {
        handler.postDelayed({
            if (view != null) return@postDelayed
            runCatching { attach() }
            handler.postDelayed({ if (!visible.value) detach() }, 1_500)
        }, 3_000)
    }

    /** Entertainment areas of the bridge (loaded in the background when the panel opens). */
    private val areas = mutableStateOf<List<app.ambisync.hue.EntertainmentArea>>(emptyList())

    /** Installed capture plugins (docs/plugins.md), read when the panel opens. */
    private val capturePlugins = mutableStateOf<List<app.ambisync.plugin.FrameSourcePlugins.Plugin>>(emptyList())
    /** Capture source shown in the panel; applied after a short pause (each change restarts the capture). */
    private val shownCapture = mutableStateOf(app.ambisync.data.CaptureSourceStore.AUTO)
    private val applyCapture = Runnable {
        val store = app.ambisync.data.CaptureSourceStore(service)
        if (store.choice != shownCapture.value) {
            store.choice = shownCapture.value
            app.ambisync.capture.CaptureEngine.restart()
        }
    }
    /** Area shown in the panel; applied after a short pause so scrolling does not restart the stream every step. */
    private val shownAreaId = mutableStateOf<String?>(null)
    private var areaPending = false
    private val applyArea = Runnable {
        areaPending = false
        val id = shownAreaId.value ?: return@Runnable
        val area = areas.value.firstOrNull { it.id == id } ?: return@Runnable
        val store = app.ambisync.hue.HueStore(service)
        if (store.areaId != id) {
            store.areaId = id
            store.areaName = area.name
        }
    }

    private fun loadAreas() {
        val store = app.ambisync.hue.HueStore(service)
        shownAreaId.value = store.areaId
        thread(name = "ambisync-quick-areas") {
            val bridge = store.load() ?: return@thread
            runCatching { bridge.client().entertainmentAreas(bridge.appKey) }
                .onSuccess { list -> handler.post { areas.value = list } }
                .onFailure { Log.w("AmbiSync", "Loading areas failed", it) }
        }
    }

    fun show() {
        color.value = ColorStore(service).load(SyncController.profile.value)
        selected.intValue = 0
        if (SyncController.state.value is LightState.SyncBox) loadBoxValues()
        loadAreas()
        capturePlugins.value = app.ambisync.plugin.FrameSourcePlugins.find(service)
        shownCapture.value = app.ambisync.data.CaptureSourceStore(service).choice
        if (view == null) attach()
        visible.value = true
        scheduleHide()
    }

    fun hide() {
        if (areaPending) {
            handler.removeCallbacks(applyArea)
            applyArea.run()
        }
        // A capture source picked just before closing still applies.
        handler.removeCallbacks(applyCapture)
        applyCapture.run()
        visible.value = false
        handler.removeCallbacks(hideRunnable)
        // Remove the window after the slide-out animation.
        handler.postDelayed({ if (!visible.value) detach() }, 300)
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
        detach()
    }

    /** Handles a key while the panel is open. Returns true if consumed. */
    fun onKey(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER -> return false
            KeyEvent.KEYCODE_HOME -> {
                hide()
                return false
            }
        }
        scheduleHide()
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> selected.intValue = (selected.intValue - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_DOWN -> selected.intValue = (selected.intValue + 1).coerceAtMost(currentRows().lastIndex)
            KeyEvent.KEYCODE_DPAD_LEFT -> change(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> change(+1)
            KeyEvent.KEYCODE_BACK -> hide()
        }
        return true
    }

    private fun change(dir: Int) {
        val rows = currentRows()
        when (val row = rows[selected.intValue.coerceAtMost(rows.lastIndex)]) {
            Row.BoxBrightness -> {
                val next = ((boxBrightness.value ?: 100) + dir * 10).coerceIn(0, 200)
                boxBrightness.value = next
                boxCommand { it.setBrightness(next) }
            }
            Row.BoxIntensity -> {
                val all = SyncBoxClient.INTENSITIES
                val i = all.indexOf(boxIntensity.value).coerceAtLeast(0)
                val next = all[(i + dir).coerceIn(0, all.lastIndex)]
                boxIntensity.value = next
                boxCommand { it.setVideoIntensity(next) }
            }
            Row.Mode -> {
                val order = listOf(Override.Auto, Override.AlwaysOn, Override.Off)
                if (SyncController.state.value == LightState.Off) {
                    SyncController.setOverride(service, Override.Auto)
                    SyncService.start(service)
                } else {
                    val i = order.indexOf(SyncController.override.value)
                    SyncController.setOverride(service, order[(i + dir + order.size) % order.size])
                }
            }
            Row.Area -> {
                val list = areas.value
                if (list.isEmpty()) return
                val i = list.indexOfFirst { it.id == shownAreaId.value }
                shownAreaId.value = list[((if (i < 0) 0 else i + dir) + list.size) % list.size].id
                handler.removeCallbacks(applyArea)
                areaPending = true
                handler.postDelayed(applyArea, AREA_APPLY_DELAY_MS)
            }
            Row.Capture -> {
                val options = listOf(app.ambisync.data.CaptureSourceStore.BUILTIN, app.ambisync.data.CaptureSourceStore.AUTO) +
                    capturePlugins.value.map { it.id }
                val i = options.indexOf(shownCapture.value).coerceAtLeast(0)
                shownCapture.value = options[(i + dir + options.size) % options.size]
                handler.removeCallbacks(applyCapture)
                handler.postDelayed(applyCapture, AREA_APPLY_DELAY_MS)
            }
            Row.Profile -> {
                // null = automatic, then the profiles in order.
                val options = listOf<ColorProfile?>(null) + ColorProfile.entries
                val i = options.indexOf(SyncController.profileOverride.value)
                SyncController.setProfileOverride(service, options[(i + dir + options.size) % options.size])
            }
            is Row.Number -> {
                val current = row.get(color.value)
                val next = (current + dir * row.step).coerceIn(row.min, row.max)
                val snapped = ((next - row.min) / row.step).roundToInt() * row.step + row.min
                val updated = row.set(color.value, snapped)
                color.value = updated
                val profile = SyncController.profile.value
                ColorStore(service).save(profile, updated)
                SyncController.onProfileEdited(profile, updated)
            }
        }
    }

    private fun loadBoxValues() {
        boxCommand { client ->
            val e = client.execution()
            handler.post {
                boxBrightness.value = e.brightness
                boxIntensity.value = e.videoIntensity.ifEmpty { null }
            }
        }
    }

    /** Sync Box calls go over the network: never on the main thread. */
    private fun boxCommand(block: (SyncBoxClient) -> Unit) {
        val box = SyncBoxStore(service).load() ?: return
        thread(name = "ambisync-quick-box") {
            runCatching { block(box.client()) }.onFailure { Log.w("AmbiSync", "Sync Box command failed", it) }
        }
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, AUTO_HIDE_MS)
    }

    private fun attach() {
        val owner = OverlayLifecycleOwner().also { it.resume() }
        val compose = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent { AmbiSyncTheme { Panel() } }
        }
        val density = service.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            (PANEL_WIDTH_DP * density).toInt(),
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.END or Gravity.TOP }
        windowManager.addView(compose, params)
        view = compose
        lifecycle = owner
    }

    private fun detach() {
        view?.let { runCatching { windowManager.removeView(it) } }
        lifecycle?.destroy()
        view = null
        lifecycle = null
    }

    @Composable
    private fun Panel() {
        val isVisible by visible
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            AnimatedVisibility(
                visible = isVisible,
                enter = slideInHorizontally { it } + fadeIn(),
                exit = slideOutHorizontally { it } + fadeOut(),
            ) {
                PanelContent()
            }
        }
    }

    @Composable
    private fun PanelContent() {
        val state by SyncController.state.collectAsState()
        val source by SyncController.source.collectAsState()
        val override by SyncController.override.collectAsState()
        val colors by SyncController.colors.collectAsState()
        val settings by color
        val sel by selected
        val brightness by boxBrightness
        val intensity by boxIntensity
        val plugins by capturePlugins
        val captureChoice by shownCapture
        val rows = rowsFor(state, plugins)
        val profileOverride by SyncController.profileOverride.collectAsState()
        val areaList by areas
        val areaId by shownAreaId
        androidx.compose.runtime.LaunchedEffect(state is LightState.SyncBox) {
            if (state is LightState.SyncBox) loadBoxValues()
        }

        Column(
            Modifier
                .fillMaxHeight()
                .width(PANEL_WIDTH_DP.dp)
                .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                .padding(horizontal = 28.dp, vertical = 36.dp),
        ) {
            Text("AmbiSync", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(6.dp))
            val activeProfile by SyncController.profile.collectAsState()
            androidx.compose.runtime.LaunchedEffect(activeProfile) { color.value = ColorStore(service).load(activeProfile) }
            Text(statusText(state, source) + if (state is LightState.Streaming) tr(" · Profil ${activeProfile.label()}", " · profile ${activeProfile.label()}") else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (colors.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    colors.take(10).forEach { c ->
                        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(Color(c.color.r, c.color.g, c.color.b)))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            rows.forEachIndexed { i, row ->
                val (title, value, fraction) = when (row) {
                    Row.Mode -> Triple("Sync", modeText(state, override), null)
                    Row.Area -> Triple(
                        tr("Bereich", "Area"),
                        areaList.firstOrNull { it.id == areaId }?.name
                            ?: app.ambisync.hue.HueStore(service).areaName ?: "…",
                        null,
                    )
                    Row.Profile -> Triple(
                        tr("Profil", "Profile"),
                        // Same style as the Sync row: just the chosen value; the active profile is in the status line.
                        profileOverride?.label() ?: tr("Automatisch", "Automatic"),
                        null,
                    )
                    Row.Capture -> Triple(
                        tr("Aufnahme", "Capture"),
                        when (captureChoice) {
                            app.ambisync.data.CaptureSourceStore.AUTO -> tr("Automatisch", "Automatic")
                            app.ambisync.data.CaptureSourceStore.BUILTIN -> tr("Eingebaut", "Built-in")
                            else -> plugins.firstOrNull { it.id == captureChoice }?.label ?: tr("Plugin fehlt", "Plugin missing")
                        },
                        null,
                    )
                    Row.BoxBrightness -> Triple(
                        tr("Helligkeit (Box)", "Brightness (box)"),
                        brightness?.let { "${(it / 2f).roundToInt()} %" } ?: "…",
                        brightness?.let { it / 200f },
                    )
                    Row.BoxIntensity -> Triple(tr("Intensität (Box)", "Intensity (box)"), intensity?.let { intensityLabel(it) } ?: "…", null)
                    is Row.Number -> {
                        val v = row.get(settings)
                        Triple(row.title, row.format(v), (v - row.min) / (row.max - row.min))
                    }
                }
                RowView(title, value, fraction, i == sel.coerceAtMost(rows.lastIndex))
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.weight(1f))
            val drm by SyncController.protectedContent.collectAsState()
            val night by SyncController.night.collectAsState()
            if (drm) {
                Text(tr("Bild geschützt (DRM) – keine Lichtfarben möglich.", "Picture protected (DRM) – no light colours possible."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
            }
            if (night) {
                Text(tr("Nachtmodus aktiv – Helligkeit reduziert.", "Night mode active – brightness reduced."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
            }
            if (state is LightState.SyncBox) {
                Text(
                    tr("HDMI läuft über die Sync Box – die Werte oben steuern die Box.", "HDMI runs through the Sync Box – the values above control the box."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    @Composable
    private fun RowView(title: String, value: String, fraction: Float?, isSelected: Boolean) {
        val bg = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent
        val fg = if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(bg)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = fg, modifier = Modifier.weight(1f))
                Text(if (isSelected) "◀ $value ▶" else value, style = MaterialTheme.typography.titleMedium, color = fg)
            }
            if (fraction != null) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }

    private sealed interface Row {
        data object Mode : Row
        data object BoxBrightness : Row
        data object BoxIntensity : Row
        data object Profile : Row
        data object Area : Row
        data object Capture : Row
        class Number(
            val title: String,
            val min: Float,
            val max: Float,
            val step: Float,
            val get: (ColorSettings) -> Float,
            val set: (ColorSettings, Float) -> ColorSettings,
            val format: (Float) -> String,
        ) : Row
    }

    private fun statusText(state: LightState, source: Source?): String =
        SyncController.problem.value?.takeIf { state != LightState.Off }?.let { tr("Fehler: ", "Error: ") + it }
            ?: baseStatusText(state, source)

    private fun baseStatusText(state: LightState, source: Source?): String = when (state) {
        LightState.Off -> tr("AmbiSync ist aus", "AmbiSync is off")
        LightState.Ready -> tr("Bereit", "Ready")
        LightState.NotConfigured -> tr("Nicht eingerichtet", "Not set up")
        is LightState.Idle -> tr("Pausiert", "Paused")
        LightState.Starting -> tr("Startet …", "Starting …")
        is LightState.Streaming -> if (state.frozen) tr("Licht gehalten", "Light held") else tr("Synchronisiert · ${state.areaName}", "Syncing · ${state.areaName}")
        is LightState.SyncBox -> tr("Sync Box synchronisiert (HDMI)", "Sync Box is syncing (HDMI)")
        is LightState.Foreign -> tr("Andere App steuert die Lampen – Modus wechseln übernimmt", "Another app controls the lamps – changing the mode takes over")
        is LightState.Error -> tr("Fehler: ${state.message}", "Error: ${state.message}")
    } + if (source is Source.Hdmi) " · HDMI" else ""

    private fun modeText(state: LightState, override: Override): String =
        if (state == LightState.Off) tr("Aus (starten mit ▶)", "Off (start with ▶)") else when (override) {
            Override.Auto -> tr("Automatisch", "Automatic")
            Override.AlwaysOn -> tr("Immer an", "Always on")
            Override.Off -> tr("Aus", "Off")
        }

    private fun intensityLabel(value: String) = when (value) {
        "subtle" -> tr("Dezent", "Subtle")
        "moderate" -> tr("Mittel", "Moderate")
        "high" -> tr("Hoch", "High")
        "intense" -> tr("Intensiv", "Intense")
        else -> value
    }

    private companion object {
        const val PANEL_WIDTH_DP = 400
        const val AUTO_HIDE_MS = 10_000L
        const val AREA_APPLY_DELAY_MS = 1_200L

        fun percent(v: Float) = "${(v * 100).roundToInt()} %"
    }
}
