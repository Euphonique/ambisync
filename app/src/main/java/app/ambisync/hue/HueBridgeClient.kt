package app.ambisync.hue

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class BridgeInfo(val id: String, val name: String, val modelId: String, val apiVersion: String)

sealed interface PairResult {
    data class Success(val appKey: String, val clientKey: String) : PairResult
    data object LinkButtonNotPressed : PairResult
    data class Error(val message: String) : PairResult
}

class HueHttpException(val code: Int, body: String) : IOException("HTTP $code: ${body.take(200)}")

/**
 * Minimal HTTPS client for one Hue bridge.
 *
 * TLS: bridges use certificates that are not in the system trust store and whose CN is the bridge id
 * instead of the IP. Without [pinnedSha256] (first contact) any certificate is accepted and recorded
 * (trust on first use); its CN is checked against the bridge id. With a pin, only that certificate is accepted.
 */
class HueBridgeClient(val ip: String, private val pinnedSha256: String? = null) {

    @Volatile var certSha256: String? = null
        private set
    @Volatile private var certCn: String? = null

    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("Client certificates not supported")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("No certificate")
            val sha = sha256(leaf.encoded)
            if (pinnedSha256 != null && !sha.equals(pinnedSha256, ignoreCase = true)) {
                throw CertificateException("Bridge certificate changed")
            }
            certSha256 = sha
            certCn = Regex("CN=([^,]+)").find(leaf.subjectX500Principal.name)?.groupValues?.get(1)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val socketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), null)
    }.socketFactory

    /** Unauthenticated basic info; also used to verify that [ip] really is a Hue bridge. */
    fun info(): BridgeInfo {
        val json = JSONObject(request("GET", "/api/0/config"))
        val info = BridgeInfo(
            id = json.optString("bridgeid").lowercase(),
            name = json.optString("name"),
            modelId = json.optString("modelid"),
            apiVersion = json.optString("apiversion"),
        )
        if (info.id.isEmpty()) throw IOException("Keine Hue Bridge unter $ip")
        val cn = certCn
        // Current bridges carry their id as CN; a mismatch means we talk to something else.
        if (cn != null && cn.matches(Regex("[0-9a-fA-F]{16}")) && !cn.equals(info.id, ignoreCase = true)) {
            throw CertificateException("Zertifikat passt nicht zur Bridge ${info.id}")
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

    fun request(method: String, path: String, body: String? = null, appKey: String? = null): String {
        val conn = URL("https://$ip$path").openConnection() as HttpsURLConnection
        try {
            conn.sslSocketFactory = socketFactory
            // Trust is enforced by the trust manager (pin / CN check), the IP never matches the CN.
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
            conn.connectTimeout = 3_000
            conn.readTimeout = 8_000
            conn.requestMethod = method
            appKey?.let { conn.setRequestProperty("hue-application-key", it) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code >= 400) conn.errorStream else conn.inputStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code >= 400) throw HueHttpException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
