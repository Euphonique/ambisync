package app.ambisync.plugin.sample

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.floor

/**
 * Example capture plugin for AmbiSync: delivers a test pattern instead of the TV picture.
 * The hue runs from left to right and moves slowly, so every lamp shows a colour that depends on
 * where it stands; useful to check lamp positions, too.
 *
 * What a plugin has to do (details in docs/plugins.md):
 * 1. Declare the service in the manifest (action, permission, meta-data): see AndroidManifest.xml.
 * 2. Return a Binder from onBind that answers the call TRANSACTION_OPEN_STREAM: AmbiSync passes
 *    one end of a socket pair as file descriptor.
 * 3. On that socket: send the handshake, then frames (RGBA, small, e.g. 160×90) whenever the
 *    picture changes. Read control bytes from AmbiSync: one byte = desired frames per second.
 * 4. Stop when the socket closes or in onDestroy (AmbiSync unbinds when the capture stops).
 */
class TestPatternSource : Service() {
    @Volatile private var running = false

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    /** The binder only carries one call: "here is your end of the connection". */
    override fun onBind(intent: Intent?): IBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != TRANSACTION_OPEN_STREAM) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(INTERFACE_DESCRIPTOR)
            val connection = data.readFileDescriptor()
            // Binder threads must return quickly: stream on an own thread.
            thread(name = "sample-plugin-stream") {
                try {
                    stream(connection)
                } catch (e: IOException) {
                    Log.i(TAG, "AmbiSync disconnected: ${e.message}")
                } finally {
                    runCatching { connection.close() }
                }
            }
            reply?.writeNoException()
            return true
        }
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    /** One AmbiSync connection: handshake, then frames until AmbiSync closes it. */
    private fun stream(connection: ParcelFileDescriptor) {
        val input = FileInputStream(connection.fileDescriptor)
        val out = DataOutputStream(FileOutputStream(connection.fileDescriptor).buffered(WIDTH * HEIGHT * 4 + 64))

        // Control messages from AmbiSync: each byte (1..60) is the desired frame rate.
        // Treat it as a hint: deliver at most this many frames per second.
        val fps = AtomicInteger(15)
        val open = AtomicBoolean(true)
        thread(name = "sample-plugin-control", isDaemon = true) {
            try {
                while (true) {
                    val b = input.read()
                    if (b < 0) break
                    if (b in 1..60) fps.set(b)
                }
            } catch (_: IOException) {
            }
            open.set(false) // AmbiSync closed the connection
        }

        // Handshake, big-endian: magic "AMBI", protocol version 1, pixel format 1 = RGBA_8888.
        out.writeInt(MAGIC)
        out.writeInt(1)
        out.writeInt(1)
        out.flush()

        val pixels = ByteArray(WIDTH * HEIGHT * 4)
        while (running && open.get()) {
            val start = SystemClock.elapsedRealtime()
            render(pixels, start / 1000.0)
            // Frame: width, height, timestamp (CLOCK_MONOTONIC in ns), payload length, RGBA rows.
            out.writeInt(WIDTH)
            out.writeInt(HEIGHT)
            out.writeLong(System.nanoTime())
            out.writeInt(pixels.size)
            out.write(pixels)
            out.flush()
            val waitMs = 1000L / fps.get() - (SystemClock.elapsedRealtime() - start)
            if (waitMs > 0) Thread.sleep(waitMs)
        }
    }

    /** Hue across the width, slowly moving; brightness falls off towards the bottom. */
    private fun render(pixels: ByteArray, seconds: Double) {
        var i = 0
        for (y in 0 until HEIGHT) {
            val value = 1.0 - 0.5 * y / (HEIGHT - 1)
            for (x in 0 until WIDTH) {
                val hue = (x.toDouble() / WIDTH + seconds / 20.0) % 1.0
                val rgb = hsvToRgb(hue, 1.0, value)
                pixels[i++] = rgb[0]
                pixels[i++] = rgb[1]
                pixels[i++] = rgb[2]
                pixels[i++] = 0xFF.toByte() // alpha
            }
        }
    }

    private fun hsvToRgb(h: Double, s: Double, v: Double): ByteArray {
        val sector = floor(h * 6).toInt()
        val f = h * 6 - sector
        val p = v * (1 - s)
        val q = v * (1 - f * s)
        val t = v * (1 - (1 - f) * s)
        val (r, g, b) = when (sector % 6) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        return byteArrayOf((r * 255).toInt().toByte(), (g * 255).toInt().toByte(), (b * 255).toInt().toByte())
    }

    private companion object {
        const val TAG = "AmbiSyncSamplePlugin"

        /** The plugin contract (docs/plugins.md): interface name and call code. */
        const val INTERFACE_DESCRIPTOR = "app.ambisync.plugin.IFrameSource"
        const val TRANSACTION_OPEN_STREAM = IBinder.FIRST_CALL_TRANSACTION
        const val MAGIC = 0x414D4249 // "AMBI"
        const val WIDTH = 160
        const val HEIGHT = 90
    }
}
