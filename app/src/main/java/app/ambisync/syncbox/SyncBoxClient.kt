package app.ambisync.syncbox

import app.ambisync.tr
import app.ambisync.net.HttpStatusException
import app.ambisync.net.PinnedHttps
import org.json.JSONObject

data class SyncBoxInfo(val id: String, val name: String, val deviceType: String, val firmware: String)

data class SyncBoxExecution(
    val syncActive: Boolean,
    val hdmiActive: Boolean,
    val mode: String,
    val hdmiSource: String,
    /** 0..200, 100 is the box default. */
    val brightness: Int = 100,
    /** Intensity of the video mode: subtle, moderate, high, intense. */
    val videoIntensity: String = "",
)

sealed interface RegisterResult {
    data class Success(val accessToken: String) : RegisterResult
    /** Button on the box not (yet) held long enough. */
    data object WaitingForButton : RegisterResult
    data class Error(val message: String) : RegisterResult
}

/**
 * Local REST API of the Hue Play HDMI Sync Box (`/api/v1`), see also the Home Assistant
 * integration / `aiohuesyncbox`.
 */
class SyncBoxClient(val ip: String, pinnedSha256: String? = null, private val token: String? = null) {
    private val http = PinnedHttps(ip, pinnedSha256)

    val certSha256: String? get() = http.certSha256

    fun info(): SyncBoxInfo {
        val o = JSONObject(http.request("GET", "/api/v1/device"))
        return SyncBoxInfo(o.getString("uniqueId"), o.optString("name"), o.optString("deviceType"), o.optString("firmwareVersion"))
    }

    /**
     * One registration attempt; succeeds only while the box is in pairing mode (button held ~3 s).
     * [appSecretBase64] must encode exactly 32 bytes, otherwise the box answers code 15 "Invalid Value".
     */
    fun register(appSecretBase64: String, instanceName: String): RegisterResult {
        val body = JSONObject()
            .put("appName", "AmbiSync")
            .put("appSecret", appSecretBase64)
            .put("instanceName", instanceName.take(16))
            .toString()
        return try {
            val o = JSONObject(http.request("POST", "/api/v1/registrations", body))
            val accessToken = o.optString("accessToken")
            if (accessToken.isNotEmpty()) RegisterResult.Success(accessToken) else RegisterResult.Error(o.toString())
        } catch (e: HttpStatusException) {
            // Only code 16 "Invalid State" means "button not pressed yet"; anything else is a real error.
            val code = runCatching { JSONObject(e.body).optInt("code", -1) }.getOrDefault(-1)
            if (code == 16) {
                RegisterResult.WaitingForButton
            } else {
                val message = runCatching { JSONObject(e.body).optString("message") }.getOrNull()
                RegisterResult.Error(tr("Sync Box lehnt die Anfrage ab: ${message ?: "HTTP ${e.code}"} (Code $code)", "Sync Box rejected the request: ${message ?: "HTTP ${e.code}"} (code $code)"))
            }
        }
    }

    fun execution(): SyncBoxExecution {
        val o = JSONObject(http.request("GET", "/api/v1/execution", headers = auth()))
        return SyncBoxExecution(
            syncActive = o.optBoolean("syncActive"),
            hdmiActive = o.optBoolean("hdmiActive"),
            mode = o.optString("mode"),
            hdmiSource = o.optString("hdmiSource"),
            brightness = o.optInt("brightness", 100),
            videoIntensity = o.optJSONObject("video")?.optString("intensity").orEmpty(),
        )
    }

    fun setSyncActive(active: Boolean) {
        http.request("PUT", "/api/v1/execution", """{"syncActive":$active}""", auth())
    }

    fun setBrightness(value: Int) {
        http.request("PUT", "/api/v1/execution", """{"brightness":${value.coerceIn(0, 200)}}""", auth())
    }

    /** [intensity] one of [INTENSITIES]; applies to the video mode used for HDMI. */
    fun setVideoIntensity(intensity: String) {
        require(intensity in INTENSITIES)
        http.request("PUT", "/api/v1/execution", """{"video":{"intensity":"$intensity"}}""", auth())
    }

    /** Name of the entertainment area the box is configured to use, if it can be determined. */
    fun hueAreaName(): String? {
        val o = JSONObject(http.request("GET", "/api/v1/hue", headers = auth()))
        val groups = o.optJSONObject("groups") ?: return null
        val groupId = o.optString("groupId")
        groups.optJSONObject(groupId)?.optString("name")?.takeIf { it.isNotEmpty() }?.let { return it }
        // Fallback: the group marked active.
        return groups.keys().asSequence().mapNotNull { groups.optJSONObject(it) }
            .firstOrNull { it.optBoolean("active") }?.optString("name")
    }

    companion object {
        val INTENSITIES = listOf("subtle", "moderate", "high", "intense")
    }

    private fun auth() = mapOf("Authorization" to "Bearer ${token ?: error("Sync Box not registered")}")
}
