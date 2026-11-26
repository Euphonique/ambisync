package app.ambisync.hue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.Inet4Address
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

data class DiscoveredBridge(val ip: String, val id: String?)

/**
 * Finds Hue bridges in the local network: mDNS (`_hue._tcp`) first, the official
 * discovery endpoint as fallback (it only sees the public IP of the network).
 */
class BridgeDiscovery(private val context: Context) {

    suspend fun discover(): List<DiscoveredBridge> {
        val local = discoverMdns(windowMs = 5_000)
        if (local.isNotEmpty()) return local
        return withContext(Dispatchers.IO) { runCatching { discoverCloud() }.getOrDefault(emptyList()) }
    }

    private suspend fun discoverMdns(windowMs: Long): List<DiscoveredBridge> {
        val manager = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val services = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val found = ConcurrentHashMap<String, DiscoveredBridge>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                services.trySend(info)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                services.close()
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        manager.discoverServices("_hue._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            withTimeoutOrNull(windowMs) {
                // Resolve one at a time: older NsdManager versions reject parallel resolves.
                for (service in services) {
                    resolve(manager, service)?.let { found[it.ip] = it }
                }
            }
        } finally {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        return found.values.sortedBy { it.ip }
    }

    @Suppress("DEPRECATION") // resolveService(info, listener) is the only variant before API 34.
    private suspend fun resolve(manager: NsdManager, service: NsdServiceInfo): DiscoveredBridge? =
        withTimeoutOrNull(3_000) {
            suspendCancellableCoroutine { cont ->
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host as? Inet4Address
                        val id = info.attributes["bridgeid"]?.let { String(it).lowercase() }
                        if (cont.isActive) cont.resume(host?.hostAddress?.let { DiscoveredBridge(it, id) })
                    }
                })
            }
        }

    private fun discoverCloud(): List<DiscoveredBridge> {
        val conn = URL("https://discovery.meethue.com/").openConnection()
        conn.connectTimeout = 4_000
        conn.readTimeout = 4_000
        val array = JSONArray(conn.getInputStream().bufferedReader().use { it.readText() })
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            DiscoveredBridge(o.getString("internalipaddress"), o.optString("id").lowercase().ifEmpty { null })
        }
    }
}
