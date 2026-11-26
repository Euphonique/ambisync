package app.ambisync.sync

import android.content.Context
import android.util.Log
import app.ambisync.capture.CaptureEngine
import app.ambisync.core.color.ChannelColor
import app.ambisync.core.color.ColorEngine
import app.ambisync.core.color.ColorSettings
import app.ambisync.core.color.ColorSmoother
import app.ambisync.hue.HueStore
import app.ambisync.hue.HueStreamer
import app.ambisync.hue.client
import app.ambisync.hue.entertainmentAreas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread

sealed interface LightState {
    data object Off : LightState
    data object NotConfigured : LightState
    data object Starting : LightState
    data class Streaming(val areaName: String, val channels: Int) : LightState
    data class Error(val message: String) : LightState
}

/**
 * Connects capture → colour engine → Hue streamer. Retries the Hue side on failure.
 * Phase 3: always streams while running; the orchestrator (phase 4) will decide when.
 */
object SyncPipeline {
    private const val TAG = "AmbiSync"

    private val _state = MutableStateFlow<LightState>(LightState.Off)
    val state: StateFlow<LightState> = _state.asStateFlow()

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
        _colors.value = emptyList()
    }

    private class NotConfigured : Exception()

    private class Runner(private val context: Context) {
        @Volatile private var active = true
        @Volatile private var streamer: HueStreamer? = null
        private var listener: CaptureEngine.FrameListener? = null
        private lateinit var worker: Thread
        private var lastUiUpdate = 0L

        fun start() {
            worker = thread(name = "ambisync-pipeline") { loop() }
        }

        fun stop() {
            active = false
            worker.interrupt()
            listener?.let { CaptureEngine.removeListener(it) }
            // Stopping talks to the bridge: do it off the caller's (main) thread.
            streamer?.let { s -> thread(name = "ambisync-hue-stop") { s.stop() } }
        }

        private fun publish(state: LightState) {
            if (active) _state.value = state
        }

        private fun loop() {
            var backoffMs = 2_000L
            while (active) {
                try {
                    runOnce()
                    backoffMs = 2_000L
                } catch (_: InterruptedException) {
                    break
                } catch (_: NotConfigured) {
                    publish(LightState.NotConfigured)
                } catch (e: Exception) {
                    if (!active) break
                    Log.w(TAG, "Hue pipeline failed", e)
                    publish(LightState.Error(e.message ?: e.javaClass.simpleName))
                }
                listener?.let { CaptureEngine.removeListener(it) }
                listener = null
                streamer?.stop()
                streamer = null
                try {
                    Thread.sleep(backoffMs)
                } catch (_: InterruptedException) {
                    break
                }
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            }
        }

        private fun runOnce() {
            val store = HueStore(context)
            val bridge = store.load()
            val areaId = store.areaId
            if (bridge == null || areaId == null) throw NotConfigured()
            publish(LightState.Starting)
            val area = bridge.client().entertainmentAreas(bridge.appKey).firstOrNull { it.id == areaId }
                ?: throw IllegalStateException("Entertainment-Bereich nicht mehr vorhanden")
            Log.i(TAG, "Area ${area.name}: ${area.channels}")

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
            publish(LightState.Streaming(area.name, area.channels.size))

            while (active && s.isRunning) Thread.sleep(500)
            if (active) throw IllegalStateException("Verbindung zur Bridge verloren")
        }
    }
}
