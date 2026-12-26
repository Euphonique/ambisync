package app.ambisync.capture

import app.ambisync.tr
import android.content.Context
import android.util.Log
import app.ambisync.core.capture.Frame
import app.ambisync.core.capture.FrameReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.EOFException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Keeps a capture session alive: open the picture source (a capture plugin, see docs/plugins.md,
 * or the built-in helper started via ADB) → read frames. On failure it retries with exponential
 * backoff until [stop] is called.
 *
 * Frames are delivered to [FrameListener]s on the capture thread (the pixel buffer is reused,
 * listeners must not keep a reference). A low-rate copy is published in [preview] for the UI.
 */
object CaptureEngine {
    /** Captures per second without video playback (menus, home screen, HDMI games). */
    const val RATE_NORMAL = 15

    /**
     * While a video plays: every capture of a 4K video frame costs the compositor ~40 ms on TV SoCs
     * and makes the video drop about one frame; 5 captures per second keep that rare.
     */
    const val RATE_VIDEO = 5

    @Volatile private var rate = RATE_NORMAL
    @Volatile private var control: ((Int) -> Unit)? = null

    /** Changes the capture rate of the running helper (no restart). */
    fun setRate(fps: Int) {
        if (fps == rate) return
        rate = fps
        control?.let { send -> runCatching { send(fps) } }
    }

    private const val TAG = "AmbiSync"
    private const val MAX_PLUGIN_FAILURES = 3
    private const val PREVIEW_INTERVAL_NS = 250_000_000L

    fun interface FrameListener {
        fun onFrame(frame: Frame)
    }

    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    private val _preview = MutableStateFlow<Frame?>(null)
    val preview: StateFlow<Frame?> = _preview.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val listeners = CopyOnWriteArrayList<FrameListener>()
    private var runner: Runner? = null

    fun addListener(listener: FrameListener) = listeners.add(listener)
    fun removeListener(listener: FrameListener) = listeners.remove(listener)

    @Synchronized
    fun start(context: Context, config: CaptureConfig = CaptureConfig()) {
        if (runner != null) return
        runner = Runner(context.applicationContext, config).also { it.start() }
    }

    /** Closes the running session: the runner reconnects with the current settings (e.g. another source). */
    fun restart() {
        runner?.restartSession()
    }

    @Synchronized
    fun stop() {
        runner?.stop()
        runner = null
        _state.value = CaptureState.Idle
    }

    private fun appendLog(line: String) {
        Log.i(TAG, line)
        _log.value = (_log.value + line).takeLast(40)
    }

    /** One start..stop lifetime. A new [start] creates a new runner, so stale threads cannot touch state. */
    private class Runner(private val context: Context, private val config: CaptureConfig) {
        @Volatile private var active = true
        @Volatile private var session: AutoCloseable? = null
        private lateinit var worker: Thread

        fun start() {
            worker = thread(name = "ambisync-capture") { loop() }
        }

        fun stop() {
            active = false
            runCatching { session?.close() }
            worker.interrupt()
        }

        fun restartSession() {
            pluginFailures = 0
            runCatching { session?.close() }
        }

        private fun publish(state: CaptureState) {
            if (active) _state.value = state
        }

        private fun loop() {
            var backoffMs = 1_000L
            while (active) {
                try {
                    runSession { backoffMs = 1_000L }
                    if (active) throw EOFException(tr("Bildstrom beendet", "Picture stream ended"))
                } catch (e: Exception) {
                    if (!active) break
                    val reason = CaptureState.reasonOf(e)
                    appendLog(tr("Fehler: ${e.message ?: e.javaClass.simpleName}", "Error: ${e.message ?: e.javaClass.simpleName}"))
                    publish(CaptureState.Error(reason, e.message ?: e.javaClass.simpleName, backoffMs))
                }
                try {
                    Thread.sleep(backoffMs)
                } catch (_: InterruptedException) {
                    break
                }
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            }
        }

        /** Consecutive plugin start failures; from [MAX_PLUGIN_FAILURES] on the built-in capture is used. */
        private var pluginFailures = 0

        private fun runSession(onRunning: () -> Unit) {
            publish(CaptureState.Connecting)
            val stream = openStream()
            session = stream
            try {
                if (!active) return
                control = { fps -> stream.sendRate(fps) }
                runCatching { stream.sendRate(rate) }
                readFrames(FrameReader(stream.input), stream.sourceName, onRunning)
            } finally {
                control = null
                runCatching { stream.close() }
                session = null
            }
        }

        /**
         * The source chosen in the settings. A plugin that fails to start falls back to the
         * built-in capture right away; after a few failures in a row it is not tried again until
         * the capture restarts.
         */
        private fun openStream(): FrameStream {
            val choice = app.ambisync.data.CaptureSourceStore(context).choice
            val plugins = if (choice == app.ambisync.data.CaptureSourceStore.BUILTIN) emptyList()
            else app.ambisync.plugin.FrameSourcePlugins.find(context)
            val plugin = when (choice) {
                app.ambisync.data.CaptureSourceStore.AUTO -> plugins.firstOrNull()
                app.ambisync.data.CaptureSourceStore.BUILTIN -> null
                else -> plugins.firstOrNull { it.id == choice }
                    ?: null.also { appendLog(tr("Gewähltes Plugin nicht installiert – eingebaute Aufnahme", "Chosen plugin not installed – built-in capture")) }
            }
            if (plugin != null && pluginFailures < MAX_PLUGIN_FAILURES) {
                try {
                    return PluginFrameStream.open(context, plugin) { appendLog(it) }.also { pluginFailures = 0 }
                } catch (e: Exception) {
                    pluginFailures++
                    Log.w(TAG, "Plugin ${plugin.id} failed", e)
                    appendLog(tr("Plugin „${plugin.label}“ fehlgeschlagen (${e.message}) – eingebaute Aufnahme", "Plugin “${plugin.label}” failed (${e.message}) – built-in capture"))
                }
            }
            return HelperFrameStream.open(context, config, { appendLog(it) }) { publish(CaptureState.StartingHelper) }
        }

        private fun readFrames(reader: FrameReader, source: String, onRunning: () -> Unit) {
            reader.readHandshake()
            var buffer: ByteArray? = null
            var windowStart = System.nanoTime()
            var windowFrames = 0
            var lastPreview = 0L
            var size = 0 to 0
            var announced = false
            var fpsLogCounter = 0

            while (active) {
                val frame = reader.readFrame(buffer) ?: return
                buffer = frame.pixels
                size = frame.width to frame.height
                if (!announced) {
                    announced = true
                    onRunning()
                    appendLog(tr("Empfange ${frame.width}×${frame.height}", "Receiving ${frame.width}×${frame.height}"))
                    publish(CaptureState.Running(frame.width, frame.height, 0f, source))
                }

                listeners.forEach { listener ->
                    try {
                        listener.onFrame(frame)
                    } catch (e: Exception) {
                        Log.w(TAG, "Frame listener failed", e)
                    }
                }

                val now = System.nanoTime()
                windowFrames++
                if (now - windowStart >= 1_000_000_000L) {
                    val fps = windowFrames * 1e9f / (now - windowStart)
                    publish(CaptureState.Running(size.first, size.second, fps, source))
                    if (++fpsLogCounter % 10 == 0) Log.d(TAG, "capture %.1f fps".format(fps))
                    windowStart = now
                    windowFrames = 0
                }
                if (now - lastPreview >= PREVIEW_INTERVAL_NS) {
                    lastPreview = now
                    _preview.value = Frame(frame.width, frame.height, frame.timestampNanos, frame.pixels.copyOf())
                }
            }
        }
    }
}
