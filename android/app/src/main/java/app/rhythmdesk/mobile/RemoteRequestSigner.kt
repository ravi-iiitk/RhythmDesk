package app.rhythmdesk.mobile

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Request authentication only; a trusted encrypted transport and pairing are still required. */
object RemoteRequestSigner {
    fun newNonce(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
    fun sign(secret: ByteArray, method: String, path: String, timestamp: Long, instance: String, nonce: String, body: String): String {
        require(secret.size >= 32 && method.matches(Regex("[A-Z]+")) && path.startsWith('/') && '\n' !in path && '\n' !in body && instance.matches(Regex("[0-9a-f]{32}")) && nonce.matches(Regex("[0-9a-f]{32}")))
        val payload = "$method\n$path\n$timestamp\n$instance\n$nonce\n$body"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
