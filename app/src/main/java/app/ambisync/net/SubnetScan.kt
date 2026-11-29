package app.ambisync.net

import android.util.Log
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Fallback discovery when mDNS is blocked (some routers / mesh systems): probes every address of
 * the own /24 network on one TCP port. Blocking, takes about 2–3 s. Callers verify the hits
 * (e.g. by asking for the device info), because many devices have port 443 open.
 */
object SubnetScan {
    fun openHosts(port: Int = 443, timeoutMs: Int = 400): List<String> {
        val own = ownIpv4() ?: return emptyList()
        val prefix = own.substringBeforeLast('.')
        val pool = Executors.newFixedThreadPool(64)
        return try {
            val tasks = (1..254).map { "$prefix.$it" }.filter { it != own }.map { ip ->
                Callable {
                    runCatching { Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }; ip }.getOrNull()
                }
            }
            pool.invokeAll(tasks, 10, TimeUnit.SECONDS).mapNotNull { f -> runCatching { f.get() }.getOrNull() }
                .also { Log.i("AmbiSync", "Subnet scan $prefix.0/24 port $port: ${it.size} host(s)") }
        } finally {
            pool.shutdownNow()
        }
    }

    /** The device's IPv4 address in the home network (Wi-Fi or Ethernet). */
    private fun ownIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    /** Accepts "192.168.1.20" style input (no host names: the TV keyboard makes those unlikely). */
    fun isValidIpv4(text: String): Boolean {
        val parts = text.trim().split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255 }
    }
}
