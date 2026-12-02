package app.ambisync.net

import app.ambisync.tr
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class HttpStatusException(val code: Int, val body: String) : IOException("HTTP $code: ${body.take(200)}")

/**
 * HTTPS to a device in the home network with a self-signed certificate (Hue Bridge, Sync Box).
 *
 * Without [pinnedSha256] (first contact) any certificate is accepted and recorded in [certSha256]
 * (trust on first use). With a pin, only exactly that certificate is accepted – unless
 * [trustedRoots] are given: then a different certificate is accepted too, if one of these roots
 * signed it and its CN is [expectedCn] (Hue bridges renew their certificate with updates).
 */
class PinnedHttps(
    val host: String,
    private val pinnedSha256: String? = null,
    private val trustedRoots: List<X509Certificate> = emptyList(),
    private val expectedCn: String? = null,
) {

    @Volatile var certSha256: String? = null
        private set

    /** CN of the server certificate, for plausibility checks. */
    @Volatile var certCn: String? = null
        private set

    private val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            throw CertificateException("Client certificates not supported")

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("No certificate")
            val sha = MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) }
            val cn = Regex("CN=([^,]+)").find(leaf.subjectX500Principal.name)?.groupValues?.get(1)
            if (pinnedSha256 != null && !sha.equals(pinnedSha256, ignoreCase = true) && !signedByTrustedRoot(leaf, cn)) {
                throw CertificateException(tr("Zertifikat von $host hat sich geändert", "Certificate of $host has changed"))
            }
            certSha256 = sha
            certCn = cn
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** Renewed certificate: signed by a known root and issued to the expected device id. */
    private fun signedByTrustedRoot(leaf: X509Certificate, cn: String?): Boolean {
        if (trustedRoots.isEmpty()) return false
        if (expectedCn != null && !expectedCn.equals(cn, ignoreCase = true)) return false
        return trustedRoots.any { root ->
            root.subjectX500Principal == leaf.issuerX500Principal && runCatching { leaf.verify(root.publicKey) }.isSuccess
        }
    }

    private val socketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), null)
    }.socketFactory

    fun request(method: String, path: String, body: String? = null, headers: Map<String, String> = emptyMap()): String {
        val conn = URL("https://$host$path").openConnection() as HttpsURLConnection
        try {
            conn.sslSocketFactory = socketFactory
            // Trust is enforced by the trust manager; the certificate CN never matches the IP.
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
            conn.connectTimeout = 3_000
            conn.readTimeout = 8_000
            conn.requestMethod = method
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code >= 400) conn.errorStream else conn.inputStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code >= 400) throw HttpStatusException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }
}
