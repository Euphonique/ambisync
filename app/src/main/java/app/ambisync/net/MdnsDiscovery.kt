package app.ambisync.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

data class MdnsService(val ip: String, val name: String, val attributes: Map<String, String>)

/** Collects resolved IPv4 services of [serviceType] (e.g. "_hue._tcp") for [windowMs]. */
suspend fun discoverMdns(context: Context, serviceType: String, windowMs: Long = 5_000): List<MdnsService> {
    val manager = context.getSystemService(NsdManager::class.java) ?: return emptyList()
    val services = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    val found = ConcurrentHashMap<String, MdnsService>()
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

    manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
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
private suspend fun resolve(manager: NsdManager, service: NsdServiceInfo): MdnsService? =
    withTimeoutOrNull(3_000) {
        suspendCancellableCoroutine { cont ->
            manager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = (info.host as? Inet4Address)?.hostAddress
                    val attrs = info.attributes.mapValues { (_, v) -> v?.let { String(it) } ?: "" }
                    if (cont.isActive) cont.resume(host?.let { MdnsService(it, info.serviceName, attrs) })
                }
            })
        }
    }
