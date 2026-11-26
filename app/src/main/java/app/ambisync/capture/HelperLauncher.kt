package app.ambisync.capture

import app.ambisync.tr
import android.content.Context
import dadb.AdbShellPacket
import dadb.AdbStream
import dadb.Dadb
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Deploys the capture helper (bundled as asset) to the device and starts it under the shell UID.
 * The helper lives as long as the shell stream: closing the ADB connection terminates it.
 */
class HelperLauncher(private val context: Context) {

    class Running(val frames: AdbStream, val shell: AutoCloseable)

    fun start(dadb: Dadb, config: CaptureConfig, log: (String) -> Unit): Running {
        val jar = extractAsset()
        // A helper from an earlier app process may still run; it would keep the display mirror alive.
        runCatching { dadb.shell("pkill -f $MAIN_CLASS") }
        dadb.push(jar, REMOTE_JAR, FILE_MODE, jar.lastModified())

        val socket = "ambisync-" + UUID.randomUUID().toString().take(8)
        val command = buildString {
            append("CLASSPATH=$REMOTE_JAR app_process / $MAIN_CLASS")
            append(" socket=$socket width=${config.width} height=${config.height} fps=${config.fps}")
        }
        val shell = dadb.openShell(command)

        val listening = CountDownLatch(1)
        val output = StringBuilder()
        thread(name = "ambisync-helper-log", isDaemon = true) {
            // Packets do not respect line boundaries; keep the unfinished tail per stream.
            val partial = mutableMapOf<Boolean, String>()
            try {
                while (true) {
                    when (val packet = shell.read()) {
                        is AdbShellPacket.StdOut, is AdbShellPacket.StdError -> {
                            val isErr = packet is AdbShellPacket.StdError
                            val text = partial.getOrDefault(isErr, "") + String(packet.payload)
                            val lines = text.split('\n')
                            partial[isErr] = lines.last()
                            lines.dropLast(1).filter { it.isNotBlank() }.forEach { line ->
                                synchronized(output) { output.appendLine(line) }
                                log(line.removePrefix("[ambisync-helper] "))
                                if ("Listening on" in line) listening.countDown()
                            }
                        }
                        is AdbShellPacket.Exit -> {
                            log(tr("Helper beendet (Code ${packet.payload.firstOrNull()?.toInt()})", "Helper exited (code ${packet.payload.firstOrNull()?.toInt()})"))
                            break
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream closed: session ended.
            }
            listening.countDown()
        }

        if (!listening.await(START_TIMEOUT_S, TimeUnit.SECONDS) || "Listening on" !in synchronized(output) { output.toString() }) {
            runCatching { shell.close() }
            throw HelperStartException(
                tr("Capture-Helper ist nicht gestartet: ", "Capture helper did not start: ") + synchronized(output) { output.toString().trim().takeLast(300) },
            )
        }

        val frames = try {
            dadb.open("localabstract:$socket")
        } catch (e: Exception) {
            runCatching { shell.close() }
            throw e
        }
        return Running(frames, shell)
    }

    private fun extractAsset(): File {
        val target = File(context.noBackupFilesDir, ASSET_NAME)
        context.assets.open(ASSET_NAME).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    private companion object {
        const val ASSET_NAME = "ambisync-helper.jar"
        const val REMOTE_JAR = "/data/local/tmp/ambisync-helper.jar"
        const val MAIN_CLASS = "app.ambisync.helper.CaptureHelper"
        const val START_TIMEOUT_S = 10L

        /** Regular file, rw-r--r-- (adb sync expects the full st_mode). */
        val FILE_MODE = "100644".toInt(8)
    }
}
