package app.ambisync.sync

import android.content.Context
import android.util.Log
import app.ambisync.capture.CaptureEngine
import app.ambisync.core.color.ChannelColor
import app.ambisync.core.color.ColorEngine
import app.ambisync.core.color.ColorSettings
import app.ambisync.core.color.ColorSmoother
import app.ambisync.core.orchestrator.Inputs
import app.ambisync.core.orchestrator.Orchestrator
import app.ambisync.core.orchestrator.Override
import app.ambisync.core.orchestrator.Source
import app.ambisync.core.orchestrator.Target
import app.ambisync.hue.EntertainmentArea
import app.ambisync.hue.HueStore
import app.ambisync.hue.HueStreamer
import app.ambisync.hue.PairedBridge
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import app.ambisync.source.SourceDetector
import app.ambisync.source.SourceRules
import app.ambisync.syncbox.SyncBoxStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread

sealed interface LightState {
    data object Off : LightState
    data object NotConfigured : LightState
    data object Idle : LightState
    data object Starting : LightState
    data class Streaming(val areaName: String, val channels: Int) : LightState
    data class SyncBox(val name: String) : LightState
    data class Error(val message: String) : LightState
}

/**
 * Decides who drives the entertainment area and performs the hand-over:
 * source detection → [Orchestrator] → own capture + streaming, Sync Box, or nothing.
 * Never lets AmbiSync and the Sync Box stream at the same time.
 */
object SyncController {
    private const val TAG = "AmbiSync"
    private const val LOOP_MS = 500L

    private val _state = MutableStateFlow<LightState>(LightState.Off)
    val state: StateFlow<LightState> = _state.asStateFlow()

    private val _source = MutableStateFlow<Source?>(null)
    val source: StateFlow<Source?> = _source.asStateFlow()

    private val _override = MutableStateFlow(Override.Auto)
    val override: StateFlow<Override> = _override.asStateFlow()

    /** Latest colours sent, for the UI (updated at most ~10×/s). */
    private val _colors = MutableStateFlow<List<ChannelColor>>(emptyList())
    val colors: StateFlow<List<ChannelColor>> = _colors.asStateFlow()

    @Volatile var settings = ColorSettings()

    private var runner: Runner? = null

    @Synchronized
    fun start(context: Context) {
        if (runner != null) return
        runner = Runner(context.applicationContext).also { it.start() }
    }

    @Synchronized
    fun stop() {
        runner?.stop()
        runner = null
        _state.value = LightState.Off
        _source.value = null
        _colors.value = emptyList()
    }

    fun setOverride(value: Override) {
        _override.value = value
    }

    private class Runner(private val context: Context) {
        @Volatile private var active = true
        private lateinit var worker: Thread

        private val hueStore = HueStore(context)
        private val syncBoxStore = SyncBoxStore(context)
        private val rules = SourceRules(context)
        private val orchestrator = Orchestrator()

        private var target: Target? = null
        private var own: OwnSession? = null
        private var ownRetryAt = 0L
        private var ownBackoffMs = 2_000L
        private var syncBoxDownUntil = 0L
        private var lastSyncBoxCheck = 0L

        fun start() {
            worker = thread(name = "ambisync-controller") { loop() }
        }

        fun stop() {
            active = false
            worker.interrupt()
        }

        private fun publish(state: LightState) {
            if (active) _state.value = state
        }

        private fun loop() {
            val detector = SourceDetector(context)
            try {
                while (active) {
                    tick(detector)
                    Thread.sleep(LOOP_MS)
                }
            } catch (_: InterruptedException) {
            } finally {
                detector.close()
                stopOwn()
            }
        }

        private fun tick(detector: SourceDetector) {
            val now = System.currentTimeMillis()
            val source = try {
                detector.detect()
            } catch (e: Exception) {
                Log.w(TAG, "Source detection failed", e)
                _source.value ?: return
            }
            if (source != _source.value) Log.i(TAG, "Source: $source")
            _source.value = source

            val syncBox = syncBoxStore.load()?.takeIf { rules.useSyncBox }
            val inputs = Inputs(
                source = source,
                sourceEnabled = rules.isEnabled(source),
                syncBoxUsable = syncBox != null && now >= syncBoxDownUntil,
                override = _override.value,
            )
            orchestrator.update(inputs, now)?.let { newTarget ->
                Log.i(TAG, "Target $target -> $newTarget (source $source)")
                target = newTarget
                ownBackoffMs = 2_000L
                ownRetryAt = 0L
                apply(newTarget)
            }

            // Keep the chosen state healthy.
            when (target) {
                Target.Own -> {
                    if (own?.isRunning != true && now >= ownRetryAt) startOwnSafely()
                    // A Sync Box may start syncing by itself when its HDMI input becomes active.
                    if (syncBox != null && now - lastSyncBoxCheck > 5_000) {
                        lastSyncBoxCheck = now
                        runCatching { if (syncBox.client().execution().syncActive) syncBox.client().setSyncActive(false) }
                    }
                }
                else -> Unit
            }
        }

        private fun apply(newTarget: Target) {
            when (newTarget) {
                Target.Own -> startOwnSafely()
                Target.SyncBox -> {
                    stopOwn()
                    val syncBox = syncBoxStore.load()
                    try {
                        syncBox!!.client().setSyncActive(true)
                        publish(LightState.SyncBox(syncBox.name))
                    } catch (e: Exception) {
                        Log.w(TAG, "Sync Box not reachable, falling back to own capture", e)
                        syncBoxDownUntil = System.currentTimeMillis() + 60_000
                        publish(LightState.Error("Sync Box nicht erreichbar – nutze eigene Aufnahme"))
                    }
                }
                Target.Idle -> {
                    stopOwn()
                    syncBoxStore.load()?.let { box -> runCatching { box.client().setSyncActive(false) } }
                    publish(LightState.Idle)
                }
            }
        }

        private fun startOwnSafely() {
            if (own?.isRunning == true) return
            stopOwn()
            val bridge = hueStore.load()
            val areaId = hueStore.areaId
            if (bridge == null || areaId == null) {
                publish(LightState.NotConfigured)
                ownRetryAt = System.currentTimeMillis() + 10_000
                return
            }
            publish(LightState.Starting)
            try {
                // Hand-over: the Sync Box must release the area first.
                syncBoxStore.load()?.let { box -> runCatching { box.client().setSyncActive(false) } }
                val area = waitUntilAreaFree(bridge, areaId)
                own = OwnSession(context, bridge, area).also { it.start() }
                ownBackoffMs = 2_000L
                publish(LightState.Streaming(area.name, area.channels.size))
            } catch (e: Exception) {
                Log.w(TAG, "Own streaming failed", e)
                stopOwn()
                publish(LightState.Error(e.message ?: e.javaClass.simpleName))
                ownRetryAt = System.currentTimeMillis() + ownBackoffMs
                ownBackoffMs = (ownBackoffMs * 2).coerceAtMost(30_000L)
            }
        }

        /** Waits (max. ~6 s) until no other streamer (e.g. the Sync Box) holds the area. */
        private fun waitUntilAreaFree(bridge: PairedBridge, areaId: String): EntertainmentArea {
            val client = bridge.client()
            repeat(12) {
                val area = client.entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId }
                    ?: throw IllegalStateException("Entertainment-Bereich nicht mehr vorhanden")
                if (area.status != "active" || it == 11) return area
                Thread.sleep(500)
            }
            error("unreachable")
        }

        private fun stopOwn() {
            own?.stop()
            own = null
            _colors.value = emptyList()
        }
    }

    /** Capture + colour engine + Hue streaming for one area. */
    private class OwnSession(private val context: Context, private val bridge: PairedBridge, private val area: EntertainmentArea) {
        private var streamer: HueStreamer? = null
        private var listener: CaptureEngine.FrameListener? = null
        private var lastUiUpdate = 0L

        val isRunning: Boolean get() = streamer?.isRunning == true

        fun start() {
            val engine = ColorEngine(area.channels, settings)
            val smoother = ColorSmoother(settings.smoothingMs)
            val s = HueStreamer(bridge, area.id, smoother) { colors ->
                val now = System.nanoTime()
                if (now - lastUiUpdate > 100_000_000L) {
                    lastUiUpdate = now
                    _colors.value = colors
                }
            }
            s.start()
            streamer = s
            val l = CaptureEngine.FrameListener { frame ->
                engine.settings = settings
                smoother.timeConstantMs = settings.smoothingMs
                smoother.setTargets(engine.process(frame))
            }
            listener = l
            CaptureEngine.addListener(l)
            CaptureEngine.start(context)
        }

        fun stop() {
            listener?.let { CaptureEngine.removeListener(it) }
            CaptureEngine.stop()
            streamer?.stop()
            streamer = null
        }
    }
}
