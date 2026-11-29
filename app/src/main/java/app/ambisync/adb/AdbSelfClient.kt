package app.ambisync.adb

import app.ambisync.tr
import android.content.Context
import android.os.Build
import dadb.AdbAuthException
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * ADB client that connects the app to the device's own adbd (network ADB on localhost),
 * which gives us shell privileges without root.
 *
 * On first use an RSA key pair is generated and stored in app-private storage. adbd then shows
 * the "Allow debugging?" dialog once; with "Always allow" later connections succeed silently.
 */
class AdbSelfClient(
    private val context: Context,
    private val host: String = "127.0.0.1",
    private val port: Int = 5555,
) {
    private val keyDir = File(context.filesDir, "adb")
    private val privateKey = File(keyDir, "adbkey")
    private val publicKey = File(keyDir, "adbkey.pub")

    /**
     * Opens and authenticates a connection. Blocks while the authorization dialog is shown.
     * [socketTimeoutMs] = 0 means no read timeout (needed for long-lived, sometimes silent streams).
     */
    @Throws(AdbSelfException::class)
    fun connect(socketTimeoutMs: Int = 0): Dadb {
        // Devices with "wireless debugging" only: open the classic port through the paired TLS connection.
        if (port == 5555 && WirelessAdb.isPaired(context) && !WirelessAdb.portOpen(5555)) {
            WirelessAdb.openClassicPort(context)
        }
        val dadb = try {
            Dadb.create(host, port, keyPair(), connectTimeout = 3_000, socketTimeout = socketTimeoutMs)
        } catch (e: Exception) {
            throw AdbSelfException.from(e)
        }
        try {
            // Forces the connection handshake (including authorization).
            dadb.supportsFeature("shell_v2")
        } catch (e: Exception) {
            runCatching { dadb.close() }
            throw AdbSelfException.from(e)
        }
        // Wireless debugging: allow AmbiSync to switch it on again after a reboot (once).
        if (WirelessAdb.isPaired(context) &&
            context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { dadb.shell("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS") }
        }
        return dadb
    }

    /** Creates the key pair if needed (shared with the wireless debugging connection). */
    fun ensureKey() {
        keyPair()
    }

    /** True once a key exists, i.e. a connection was attempted before. */
    fun hasKey(): Boolean = privateKey.exists() && publicKey.exists()

    private fun keyPair(): AdbKeyPair = synchronized(lock) {
        if (!privateKey.exists() || !publicKey.exists()) {
            AdbKeyPair.generate(privateKey, publicKey)
            // dadb writes "unknown@unknown" as key name; adbd shows it in its dialog and key list.
            val key = publicKey.readText().substringBefore(' ')
            publicKey.writeText("$key AmbiSync@${Build.MODEL.replace(' ', '_')}")
        }
        AdbKeyPair.read(privateKey, publicKey)
    }

    private companion object {
        val lock = Any()
    }
}

/** ADB connection failure, classified so the UI can show a helpful hint. */
class AdbSelfException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason {
        /** Nothing listens on the port: network debugging is switched off. */
        Disabled,

        /** The authorization dialog was declined or timed out. */
        Unauthorized,

        /** Anything else (connection dropped, protocol error, ...). */
        Failed,
    }

    companion object {
        fun from(e: Throwable): AdbSelfException = when {
            e is AdbSelfException -> e
            e.anyCause<ConnectException>() ->
                AdbSelfException(Reason.Disabled, tr("Netzwerk-Debugging (ADB) ist nicht erreichbar", "Network debugging (ADB) is not reachable"), e)
            e.anyCause<AdbAuthException>() || e.anyCause<SocketTimeoutException>() ->
                AdbSelfException(Reason.Unauthorized, tr("Debugging wurde nicht erlaubt", "Debugging was not allowed"), e)
            else -> AdbSelfException(Reason.Failed, e.message ?: e.javaClass.simpleName, e)
        }

        private inline fun <reified T : Throwable> Throwable.anyCause(): Boolean =
            generateSequence(this) { it.cause }.any { it is T }
    }
}
