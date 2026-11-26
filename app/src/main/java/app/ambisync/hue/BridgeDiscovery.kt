package app.ambisync.hue

import android.content.Context
import app.ambisync.net.discoverMdns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.URL

data class DiscoveredBridge(val ip: String, val id: String?)

/**
 * Finds Hue bridges in the local network: mDNS (`_hue._tcp`) first, the official
 * discovery endpoint as fallback (it only sees the public IP of the network).
 */
class BridgeDiscovery(private val context: Context) {

    suspend fun discover(): List<DiscoveredBridge> {
        val local = discoverMdns(context, "_hue._tcp").map { DiscoveredBridge(it.ip, it.attributes["bridgeid"]?.lowercase()) }
        if (local.isNotEmpty()) return local
        return withContext(Dispatchers.IO) { runCatching { discoverCloud() }.getOrDefault(emptyList()) }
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
