package app.rhythmdesk.mobile

import java.net.URL
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** HTTPS client pinned to the laptop certificate obtained through trusted pairing. Call from a background thread. */
class PinnedLaptopClient(private val host: String, private val port: Int, private val deviceId: String, secret: ByteArray, fingerprint: ByteArray) {
    private val secret = secret.copyOf()
    private val fingerprint = fingerprint.copyOf()
    init {
        require(port in 1..65535 && this.secret.size >= 32 && this.fingerprint.size == 32)
        require(deviceId.matches(Regex("[a-zA-Z0-9_-]{1,80}")))
        val parts = host.split('.')
        require(parts.size == 4 && parts.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() in 0..255 })
    }
    private fun readLimited(stream: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            if (output.size() + count > limit) throw java.io.IOException("Laptop response is too large")
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
    fun request(method: String, path: String, body: String = ""): String {
        require((method == "GET" && path == "/v1/status" && body.isEmpty()) || (method == "POST" && (path == "/v1/action" || path == "/v1/pair")))
        require(body.toByteArray(Charsets.UTF_8).size <= 16 * 1024 && '\n' !in body)
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) { throw CertificateException("Client certificates are not accepted") }
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw CertificateException("Missing laptop certificate")
                cert.checkValidity()
                if (!MessageDigest.isEqual(fingerprint, MessageDigest.getInstance("SHA-256").digest(cert.encoded))) throw CertificateException("Laptop certificate changed")
            }
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trust), SecureRandom())
        fun open(route: String): HttpsURLConnection {
            val result = URL("https://$host:$port$route").openConnection() as HttpsURLConnection
            result.sslSocketFactory = context.socketFactory
            // Identity is authenticated by the certificate fingerprint, not its self-signed hostname.
            result.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            result.connectTimeout = 5000; result.readTimeout = 5000
            return result
        }
        val challenge = open("/v1/challenge")
        val instance = try {
            if (challenge.responseCode != 200) throw java.io.IOException("Laptop challenge unavailable")
            val bytes = challenge.inputStream.use { readLimited(it, 512) }
            val text = bytes.toString(Charsets.UTF_8)
            Regex("""\{"instance":"([0-9a-f]{32})"}""").matchEntire(text)?.groupValues?.get(1)
                ?: throw java.io.IOException("Invalid laptop challenge")
        } finally { challenge.disconnect() }
        val time = System.currentTimeMillis()
        val nonce = RemoteRequestSigner.newNonce()
        val connection = open(path)
        connection.requestMethod = method
        connection.setRequestProperty("x-rhythm-device", deviceId)
        connection.setRequestProperty("x-rhythm-time", time.toString())
        connection.setRequestProperty("x-rhythm-instance", instance)
        connection.setRequestProperty("x-rhythm-nonce", nonce)
        connection.setRequestProperty("x-rhythm-signature", RemoteRequestSigner.sign(secret, method, path, time, instance, nonce, body))
        try {
            if (method == "POST") {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (connection.responseCode != 200) throw java.io.IOException("Laptop rejected request (${connection.responseCode})")
            val bytes = connection.inputStream.use { readLimited(it, 65_536) }
            return bytes.toString(Charsets.UTF_8)
        } finally { connection.disconnect() }
    }
}
