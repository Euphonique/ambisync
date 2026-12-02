package app.ambisync.hue

import app.ambisync.tr
import app.ambisync.net.PinnedHttps
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.cert.CertificateException

data class BridgeInfo(val id: String, val name: String, val modelId: String, val apiVersion: String)

sealed interface PairResult {
    data class Success(val appKey: String, val clientKey: String) : PairResult
    data object LinkButtonNotPressed : PairResult
    data class Error(val message: String) : PairResult
}

/** Minimal client for one Hue bridge (pairing via v1 API, everything else via CLIP v2). */
class HueBridgeClient(
    val ip: String,
    pinnedSha256: String? = null,
    /** Paired bridge id: a renewed certificate is accepted if Hue signed it for this id. */
    bridgeId: String? = null,
) {
    private val http = PinnedHttps(ip, pinnedSha256, HueRootCa.certificates, bridgeId)

    val certSha256: String? get() = http.certSha256

    /** Unauthenticated basic info; also verifies that [ip] really is a Hue bridge. */
    fun info(): BridgeInfo {
        val json = JSONObject(request("GET", "/api/0/config"))
        val info = BridgeInfo(
            id = json.optString("bridgeid").lowercase(),
            name = json.optString("name"),
            modelId = json.optString("modelid"),
            apiVersion = json.optString("apiversion"),
        )
        if (info.id.isEmpty()) throw IOException(tr("Keine Hue Bridge unter $ip", "No Hue Bridge at $ip"))
        val cn = http.certCn
        // Current bridges carry their id as CN; a mismatch means we talk to something else.
        if (cn != null && cn.matches(Regex("[0-9a-fA-F]{16}")) && !cn.equals(info.id, ignoreCase = true)) {
            throw CertificateException(tr("Zertifikat passt nicht zur Bridge ${info.id}", "Certificate does not match bridge ${info.id}"))
        }
        return info
    }

    /** One pairing attempt. Returns [PairResult.LinkButtonNotPressed] until the link button was pressed. */
    fun pair(deviceType: String): PairResult {
        val body = JSONObject().put("devicetype", deviceType).put("generateclientkey", true).toString()
        val first = JSONArray(request("POST", "/api", body)).getJSONObject(0)
        first.optJSONObject("success")?.let {
            return PairResult.Success(it.getString("username"), it.getString("clientkey"))
        }
        val error = first.optJSONObject("error")
        return if (error?.optInt("type") == 101) {
            PairResult.LinkButtonNotPressed
        } else {
            PairResult.Error(error?.optString("description") ?: first.toString())
        }
    }

    fun request(method: String, path: String, body: String? = null, appKey: String? = null): String =
        http.request(method, path, body, if (appKey != null) mapOf("hue-application-key" to appKey) else emptyMap())
}
