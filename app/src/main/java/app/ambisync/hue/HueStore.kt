package app.ambisync.hue

import android.content.Context
import app.ambisync.data.SecretBox

/** A bridge the app is paired with. [appKey] and [clientKey] are secrets. */
data class PairedBridge(
    val id: String,
    val ip: String,
    val name: String,
    /** SHA-256 of the bridge's TLS certificate, pinned at pairing time. */
    val certSha256: String,
    val appKey: String,
    val clientKey: String,
)

/** Persists the paired bridge; secrets are encrypted with a Keystore key. */
class HueStore(context: Context) {
    private val prefs = context.getSharedPreferences("hue", Context.MODE_PRIVATE)
    private val box = SecretBox()

    fun load(): PairedBridge? {
        val id = prefs.getString("id", null) ?: return null
        return try {
            PairedBridge(
                id = id,
                ip = prefs.getString("ip", null) ?: return null,
                name = prefs.getString("name", "") ?: "",
                certSha256 = prefs.getString("cert", "") ?: "",
                appKey = box.decrypt(prefs.getString("app_key", null) ?: return null),
                clientKey = box.decrypt(prefs.getString("client_key", null) ?: return null),
            )
        } catch (e: Exception) {
            null // Keystore key lost (e.g. app data restored elsewhere): pair again.
        }
    }

    fun save(bridge: PairedBridge) {
        prefs.edit()
            .putString("id", bridge.id)
            .putString("ip", bridge.ip)
            .putString("name", bridge.name)
            .putString("cert", bridge.certSha256)
            .putString("app_key", box.encrypt(bridge.appKey))
            .putString("client_key", box.encrypt(bridge.clientKey))
            .apply()
    }

    /** Selected entertainment area (id + name for display). */
    var areaId: String?
        get() = prefs.getString("area_id", null)
        set(value) = prefs.edit().putString("area_id", value).apply()

    var areaName: String?
        get() = prefs.getString("area_name", null)
        set(value) = prefs.edit().putString("area_name", value).apply()

    /** Light state before syncing started (lightId → restore body), see [HueLights.snapshot]. */
    var snapshot: org.json.JSONObject?
        get() = prefs.getString("snapshot", null)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
        set(value) = prefs.edit().putString("snapshot", value?.toString()).apply()

    /** "Name · IP" without decrypting anything, for summaries. */
    fun bridgeSummary(): String? = prefs.getString("ip", null)?.let { "${prefs.getString("name", "")} · $it" }

    fun clear() = prefs.edit().clear().apply()
}
