package app.ambisync.hue

import android.util.Log
import app.ambisync.core.color.ChannelColor
import app.ambisync.core.color.ColorSmoother
import app.ambisync.core.hue.HueStreamPacket
import org.bouncycastle.tls.BasicTlsPSKIdentity
import org.bouncycastle.tls.CipherSuite
import org.bouncycastle.tls.DTLSClientProtocol
import org.bouncycastle.tls.DTLSTransport
import org.bouncycastle.tls.PSKTlsClient
import org.bouncycastle.tls.ProtocolVersion
import org.bouncycastle.tls.UDPTransport
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Streams colours to a Hue entertainment area over DTLS 1.2 (PSK) on UDP 2100.
 *
 * A send loop at [rateHz] advances the [smoother] and sends the current colours, independent of
 * the capture frame rate (the bridge also needs regular packets to keep the stream alive).
 */
class HueStreamer(
    private val bridge: PairedBridge,
    private val areaId: String,
    private val smoother: ColorSmoother,
    private val rateHz: Int = 50,
    /** White balance per channel from the calibration, applied right before sending. */
    private val gains: () -> Map<Int, app.ambisync.core.color.ChannelGains> = { emptyMap() },
    /** Last-minute changes to the colours (e.g. briefly highlighting one lamp in the settings). */
    private val transform: (List<ChannelColor>) -> List<ChannelColor> = { it },
    private val onColors: (List<ChannelColor>) -> Unit = {},
) {
    @Volatile private var running = false
    private var transport: DTLSTransport? = null
    private var socket: DatagramSocket? = null
    private var worker: Thread? = null

    /** Blocking: enables streaming on the bridge and performs the DTLS handshake. */
    fun start() {
        val client = bridge.client()
        client.setStreaming(bridge.appKey, areaId, true)

        val udp = DatagramSocket().apply { connect(InetSocketAddress(bridge.ip, 2100)) }
        socket = udp
        val psk = hexToBytes(bridge.clientKey)
        val tlsClient = object : PSKTlsClient(BcTlsCrypto(SecureRandom()), BasicTlsPSKIdentity(bridge.appKey, psk)) {
            override fun getSupportedVersions(): Array<ProtocolVersion> = ProtocolVersion.DTLSv12.only()
            override fun getSupportedCipherSuites() = intArrayOf(CipherSuite.TLS_PSK_WITH_AES_128_GCM_SHA256)
            override fun getHandshakeTimeoutMillis() = 5_000
        }
        transport = try {
            DTLSClientProtocol().connect(tlsClient, UDPTransport(udp, 1500))
        } catch (e: Exception) {
            runCatching { udp.close() }
            runCatching { client.setStreaming(bridge.appKey, areaId, false) }
            throw e
        }

        running = true
        worker = thread(name = "ambisync-hue", isDaemon = true) { sendLoop() }
    }

    private fun sendLoop() {
        val intervalNs = 1_000_000_000L / rateHz
        var sequence = 0
        var last = System.nanoTime()
        var next = last
        try {
            while (running) {
                val now = System.nanoTime()
                val colors = smoother.step((now - last) / 1e6f)
                last = now
                if (colors.isNotEmpty()) {
                    val g = gains()
                    val gained = if (g.isEmpty()) colors else colors.map { c -> g[c.channelId]?.let { ChannelColor(c.channelId, it.apply(c.color)) } ?: c }
                    val out = transform(gained)
                    val packet = HueStreamPacket.encode(areaId, sequence++ and 0xFF, out)
                    transport?.send(packet, 0, packet.size)
                    onColors(colors)
                }
                next += intervalNs
                val sleepNs = next - System.nanoTime()
                if (sleepNs > 0) Thread.sleep(sleepNs / 1_000_000, (sleepNs % 1_000_000).toInt())
                else next = System.nanoTime()
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (running) Log.w("AmbiSync", "Hue send loop failed", e)
            running = false
        }
    }

    val isRunning get() = running

    /**
     * Blocking: closes DTLS and disables streaming on the bridge. [release] = false keeps the
     * bridge's streaming state, e.g. when another app has taken the area over meanwhile.
     */
    fun stop(release: Boolean = true) {
        running = false
        worker?.interrupt()
        worker?.join(500)
        runCatching { transport?.close() }
        runCatching { socket?.close() }
        if (release) runCatching { bridge.client().setStreaming(bridge.appKey, areaId, false) }
    }

    private fun hexToBytes(hex: String) = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
