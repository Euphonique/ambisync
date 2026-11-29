package app.ambisync.adb

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.RSAPublicKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * "Wireless debugging" (Android 11+): devices that no longer offer classic network ADB on port 5555
 * only accept a TLS connection on a random port, after pairing once with a six-digit code.
 *
 * AmbiSync pairs once (the code is read from the pairing window by [PairingService]) and then,
 * whenever port 5555 is closed, connects via TLS and runs `tcpip:5555`. From there on everything
 * uses the classic connection as before. The same RSA key is used for both ways, so adbd knows it.
 */
object WirelessAdb {
    private const val TAG = "AmbiSync"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

    /** Wireless debugging exists from Android 11. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 30

    fun isPaired(context: Context): Boolean = prefs(context).getBoolean("paired", false)

    fun wirelessDebuggingOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, ADB_WIFI_ENABLED, 0) == 1

    fun pairingServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val me = ComponentName(context, PairingService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    /** Pairs with the code shown in the pairing window. Blocking. */
    fun pair(context: Context, port: Int, code: String): Boolean {
        if (!supported) return false
        return try {
            Manager(context).use { it.pair("127.0.0.1", port, code) }.also { ok ->
                if (ok) prefs(context).edit().putBoolean("paired", true).apply()
                Log.i(TAG, "Wireless debugging pairing on port $port: ${if (ok) "ok" else "failed"}")
            }
        } catch (e: Throwable) { // also UnsatisfiedLinkError on x86 release builds (no TLS library)
            Log.w(TAG, "Wireless debugging pairing failed", e)
            false
        }
    }

    /**
     * Port 5555 closed, but paired: connect via TLS (port found by mDNS) and switch adbd to classic
     * network ADB on 5555 again (lasts until the next reboot). Blocking, up to ~20 s.
     */
    fun openClassicPort(context: Context): Boolean {
        if (!supported || !isPaired(context)) return false
        ensureWirelessDebuggingOn(context)
        try {
            Manager(context).use { manager ->
                if (!manager.connectTls(context, 10_000)) return false
                manager.openStream("tcpip:5555").use { stream ->
                    // adbd answers "restarting in TCP mode port: 5555" and restarts.
                    val buffer = ByteArray(256)
                    runCatching { stream.read(buffer, 0, buffer.size) }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Wireless debugging: TLS connection failed", e)
            return false
        }
        repeat(20) {
            if (portOpen(5555)) {
                Log.i(TAG, "Wireless debugging: classic port 5555 opened")
                return true
            }
            Thread.sleep(500)
        }
        return false
    }

    /**
     * After a reboot some devices switch wireless debugging off. With the permission AmbiSync
     * grants itself after the first connection it can switch it on again (works silently once the
     * user chose "Always allow on this network").
     */
    private fun ensureWirelessDebuggingOn(context: Context) {
        if (wirelessDebuggingOn(context)) return
        if (context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return
        runCatching { Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 1) }
            .onFailure { Log.w(TAG, "Could not switch wireless debugging on", it) }
        Thread.sleep(2_000)
    }

    fun portOpen(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
        true
    }.getOrDefault(false)

    private fun prefs(context: Context) = context.getSharedPreferences("adb_wireless", Context.MODE_PRIVATE)

    /** libadb connection manager using AmbiSync's existing ADB key (see [AdbSelfClient]). */
    private class Manager(private val context: Context) : AbsAdbConnectionManager() {
        private val dir = File(context.filesDir, "adb")
        private val key: PrivateKey
        private val cert: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(10, TimeUnit.SECONDS)
            AdbSelfClient(context).ensureKey()
            key = readPrivateKey(File(dir, "adbkey"))
            cert = loadOrCreateCertificate(File(dir, "adbkey.crt"), key)
        }

        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "AmbiSync@" + Build.MODEL.replace(' ', '_')

        private fun readPrivateKey(file: File): PrivateKey = PEMParser(file.reader()).use { parser ->
            val converter = JcaPEMKeyConverter()
            when (val obj = parser.readObject()) {
                is PrivateKeyInfo -> converter.getPrivateKey(obj)
                is PEMKeyPair -> converter.getKeyPair(obj).private
                else -> error("Unknown ADB key format: ${obj?.javaClass}")
            }
        }

        private fun loadOrCreateCertificate(file: File, privateKey: PrivateKey): Certificate {
            if (file.exists()) {
                runCatching { return CertificateFactory.getInstance("X.509").generateCertificate(file.inputStream()) }
            }
            val rsa = privateKey as RSAPrivateCrtKey
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(rsa.modulus, rsa.publicExponent))
            val name = X500Name("CN=AmbiSync")
            val now = System.currentTimeMillis()
            val holder = JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(now), Date(now - 86_400_000L), Date(now + 30L * 365 * 86_400_000L), name, publicKey,
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(privateKey))
            val certificate = JcaX509CertificateConverter().getCertificate(holder)
            file.writeBytes(certificate.encoded)
            return certificate
        }
    }
}
