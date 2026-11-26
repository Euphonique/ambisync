package app.ambisync.syncbox

import android.content.Context
import app.ambisync.data.SecretBox

data class PairedSyncBox(val id: String, val ip: String, val name: String, val certSha256: String, val token: String) {
    fun client() = SyncBoxClient(ip, certSha256.ifEmpty { null }, token)
}

class SyncBoxStore(context: Context) {
    private val prefs = context.getSharedPreferences("syncbox", Context.MODE_PRIVATE)
    private val box = SecretBox()

    fun load(): PairedSyncBox? {
        val id = prefs.getString("id", null) ?: return null
        return try {
            PairedSyncBox(
                id = id,
                ip = prefs.getString("ip", null) ?: return null,
                name = prefs.getString("name", "") ?: "",
                certSha256 = prefs.getString("cert", "") ?: "",
                token = box.decrypt(prefs.getString("token", null) ?: return null),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun save(syncBox: PairedSyncBox) {
        prefs.edit()
            .putString("id", syncBox.id)
            .putString("ip", syncBox.ip)
            .putString("name", syncBox.name)
            .putString("cert", syncBox.certSha256)
            .putString("token", box.encrypt(syncBox.token))
            .apply()
    }

    /** Cheap check without decrypting the token. */
    fun isPaired() = prefs.contains("token")

    /** "Name · IP" without decrypting anything, for summaries. */
    fun summary(): String? = prefs.getString("ip", null)?.let { "${prefs.getString("name", "")} · $it" }

    fun clear() = prefs.edit().clear().apply()
}
