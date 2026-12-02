package app.ambisync.net

import android.content.Context
import android.util.Log
import app.ambisync.hue.BridgeDiscovery
import app.ambisync.hue.HueBridgeClient
import app.ambisync.hue.HueStore
import app.ambisync.syncbox.SyncBoxClient
import app.ambisync.syncbox.SyncBoxStore
import kotlinx.coroutines.runBlocking

/**
 * Follows a paired bridge / Sync Box to a new IP address (e.g. the router handed out another one),
 * without pairing again: the device is found again by discovery and recognised by its id; the
 * pinned certificate stays the same. Blocking; at most one attempt per minute and device.
 */
object DeviceLocator {
    private const val TAG = "AmbiSync"
    @Volatile private var lastBridgeTry = 0L
    @Volatile private var lastBoxTry = 0L

    /** True if the bridge moved and the stored IP was updated. */
    fun relocateBridge(context: Context): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBridgeTry < 60_000) return false
        lastBridgeTry = now
        val store = HueStore(context)
        val bridge = store.load() ?: return false
        val pin = bridge.certSha256.ifEmpty { null }
        // Still answering as this bridge at the old address: nothing moved (just a hiccup).
        if (runCatching { HueBridgeClient(bridge.ip, pin, bridge.id).info().id == bridge.id }.getOrDefault(false)) return false
        fun matches(ip: String) = ip != bridge.ip && runCatching { HueBridgeClient(ip, pin, bridge.id).info().id == bridge.id }.getOrDefault(false)
        val found = runCatching { runBlocking { BridgeDiscovery(context).discover() }.map { it.ip } }.getOrDefault(emptyList())
        val ip = found.firstOrNull(::matches) ?: SubnetScan.openHosts(443).firstOrNull(::matches) ?: return false
        store.save(bridge.copy(ip = ip))
        Log.i(TAG, "Bridge ${bridge.name} moved: ${bridge.ip} -> $ip")
        return true
    }

    /** True if the Sync Box moved and the stored IP was updated. */
    fun relocateSyncBox(context: Context): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBoxTry < 60_000) return false
        lastBoxTry = now
        val store = SyncBoxStore(context)
        val box = store.load() ?: return false
        val pin = box.certSha256.ifEmpty { null }
        if (runCatching { SyncBoxClient(box.ip, pin).info().id == box.id }.getOrDefault(false)) return false
        fun matches(ip: String) = ip != box.ip && runCatching { SyncBoxClient(ip, pin).info().id == box.id }.getOrDefault(false)
        val found = runCatching { runBlocking { discoverMdns(context, "_huesync._tcp") }.map { it.ip } }.getOrDefault(emptyList())
        val ip = found.firstOrNull(::matches) ?: SubnetScan.openHosts(443).firstOrNull(::matches) ?: return false
        store.save(box.copy(ip = ip))
        Log.i(TAG, "Sync Box ${box.name} moved: ${box.ip} -> $ip")
        return true
    }
}
