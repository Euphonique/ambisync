package app.ambisync.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import app.ambisync.adb.AdbSelfClient
import app.ambisync.plugin.FrameSourcePlugins
import app.ambisync.tr
import dadb.Dadb
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One open picture stream in the format of docs/protocol.md (handshake, then RGBA frames), from
 * the built-in capture helper or from a capture plugin. Closing it stops the source.
 */
interface FrameStream : AutoCloseable {
    val input: InputStream

    /** Name for status and log, e.g. "Screenshot" or the plugin's label. */
    val sourceName: String

    /** Control message: desired frames per second (1..60). Advisory for plugins. */
    fun sendRate(fps: Int)
}

/** Built-in capture: helper started via ADB under the shell user, frames through the ADB tunnel. */
class HelperFrameStream private constructor(
    private val dadb: Dadb,
    private val helper: HelperLauncher.Running,
) : FrameStream {
    override val input: InputStream = helper.frames.source.inputStream()
    override val sourceName: String = tr("Eingebaut", "Built-in")
    private val lock = Any()

    override fun sendRate(fps: Int) {
        synchronized(lock) {
            helper.frames.sink.writeByte(fps.coerceIn(1, 60))
            helper.frames.sink.flush()
        }
    }

    override fun close() {
        runCatching { helper.frames.close() }
        runCatching { dadb.close() }
    }

    companion object {
        fun open(context: Context, config: CaptureConfig, log: (String) -> Unit, onConnected: () -> Unit): HelperFrameStream {
            log(tr("Verbinde mit ADB (localhost) …", "Connecting to ADB (localhost) …"))
            val dadb = AdbSelfClient(context).connect()
            try {
                onConnected()
                log(tr("Starte Capture-Helper …", "Starting capture helper …"))
                return HelperFrameStream(dadb, HelperLauncher(context).start(dadb, config, log))
            } catch (e: Exception) {
                runCatching { dadb.close() }
                throw e
            }
        }
    }
}

/**
 * Capture plugin (see docs/plugins.md): AmbiSync binds the plugin's service while capturing,
 * creates a socket pair and hands one end to the plugin with a binder call; the plugin speaks the
 * frame protocol over it. (Apps may not connect to each other's unix sockets, SELinux forbids it,
 * but passing a descriptor over binder is allowed. Only AmbiSync can bind, so nobody else can
 * inject frames.)
 */
class PluginFrameStream private constructor(
    private val context: Context,
    private val connection: ServiceConnection,
    private val local: ParcelFileDescriptor,
    override val sourceName: String,
) : FrameStream {
    override val input: InputStream = FileInputStream(local.fileDescriptor)
    private val output = FileOutputStream(local.fileDescriptor)
    private val lock = Any()

    override fun sendRate(fps: Int) {
        synchronized(lock) {
            output.write(fps.coerceIn(1, 60))
            output.flush()
        }
    }

    override fun close() {
        // Shutting down the socket ends a blocking read on the capture thread and tells the plugin.
        runCatching { android.system.Os.shutdown(local.fileDescriptor, android.system.OsConstants.SHUT_RDWR) }
        runCatching { local.close() }
        runCatching { context.unbindService(connection) }
    }

    companion object {
        private const val BIND_TIMEOUT_S = 5L

        fun open(context: Context, plugin: FrameSourcePlugins.Plugin, log: (String) -> Unit): PluginFrameStream {
            log(tr("Starte Plugin „${plugin.label}“ …", "Starting plugin “${plugin.label}” …"))
            val bound = CountDownLatch(1)
            var binder: IBinder? = null
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    binder = service
                    bound.countDown()
                }
                override fun onNullBinding(name: ComponentName?) = bound.countDown()
                override fun onServiceDisconnected(name: ComponentName?) {}
            }
            val intent = Intent(FrameSourcePlugins.ACTION).setComponent(plugin.component)
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                runCatching { context.unbindService(connection) }
                throw IOException(tr("Plugin „${plugin.label}“ lässt sich nicht starten", "Plugin “${plugin.label}” cannot be started"))
            }
            try {
                if (!bound.await(BIND_TIMEOUT_S, TimeUnit.SECONDS)) {
                    throw IOException(tr("Plugin „${plugin.label}“ antwortet nicht", "Plugin “${plugin.label}” does not respond"))
                }
                val service = binder
                    ?: throw IOException(tr("Plugin „${plugin.label}“ liefert keinen Binder (onBind gibt null zurück)", "Plugin “${plugin.label}” returns no binder (onBind returns null)"))
                val pair = ParcelFileDescriptor.createSocketPair()
                try {
                    openStream(service, pair[1])
                } catch (e: Exception) {
                    runCatching { pair[0].close() }
                    throw e
                } finally {
                    // The plugin has its own copy now (binder duplicates the descriptor).
                    runCatching { pair[1].close() }
                }
                return PluginFrameStream(context, connection, pair[0], plugin.label)
            } catch (e: Exception) {
                runCatching { context.unbindService(connection) }
                throw e
            }
        }

        /** Binder call TRANSACTION_OPEN_STREAM: hands the plugin its end of the socket pair. */
        private fun openStream(service: IBinder, remote: ParcelFileDescriptor) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(FrameSourcePlugins.INTERFACE_DESCRIPTOR)
                data.writeFileDescriptor(remote.fileDescriptor)
                if (!service.transact(FrameSourcePlugins.TRANSACTION_OPEN_STREAM, data, reply, 0)) {
                    throw IOException("Plugin does not implement ${FrameSourcePlugins.INTERFACE_DESCRIPTOR}")
                }
                reply.readException()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }
}
