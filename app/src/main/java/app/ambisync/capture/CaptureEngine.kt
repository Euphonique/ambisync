package app.ambisync.capture

import app.ambisync.tr
import android.content.Context
import android.util.Log
import app.ambisync.adb.AdbSelfClient
import app.ambisync.core.capture.Frame
import app.ambisync.core.capture.FrameReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.EOFException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Keeps a capture session alive: connect via ADB → start helper → read frames.
 * On failure it retries with exponential backoff until [stop] is called.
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

        private fun runSession(onRunning: () -> Unit) {
            publish(CaptureState.Connecting)
            appendLog(tr("Verbinde mit ADB (localhost) …", "Connecting to ADB (localhost) …"))
            val dadb = AdbSelfClient(context).connect()
            session = dadb
            try {
                if (!active) return
                publish(CaptureState.StartingHelper)
                appendLog(tr("Starte Capture-Helper …", "Starting capture helper …"))
                val helper = HelperLauncher(context).start(dadb, config) { appendLog(it) }
                helper.frames.use {
                    val lock = Any()
                    val send: (Int) -> Unit = { fps ->
                        synchronized(lock) {
                            helper.frames.sink.writeByte(fps.coerceIn(1, 60))
                            helper.frames.sink.flush()
                        }
                    }
                    control = send
                    runCatching { send(rate) }
                    try {
                        readFrames(FrameReader(helper.frames.source.inputStream()), onRunning)
                    } finally {
                        control = null
                    }
                }
            } finally {
                runCatching { dadb.close() }
                session = null
            }
        }

        private fun readFrames(reader: FrameReader, onRunning: () -> Unit) {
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
                    publish(CaptureState.Running(frame.width, frame.height, 0f))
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
                    publish(CaptureState.Running(size.first, size.second, fps))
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
