package app.rhythmdesk.mobile

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.security.cert.CertificateException

/** Only fixed diagnostic categories leave this class; pairing codes and exceptions may contain secrets. */
object PairingDiagnostics {
    fun log(message: String, warning: Boolean = false) {
        runCatching { if (warning) android.util.Log.w("RhythmDeskPairing", message) else android.util.Log.i("RhythmDeskPairing", message) }
    }
    fun types(error: Throwable): String = generateSequence(error) { it.cause }.take(6)
        .map { it.javaClass.simpleName.replace(Regex("[^A-Za-z0-9_]"), "").take(80) }.joinToString(" -> ")
    fun category(error: Throwable, stage: String): String {
        val causes = generateSequence(error) { it.cause }.take(12).toList()
        return when {
            stage == "parse" -> "invalid_or_expired_code"
            stage == "save" -> "secure_storage_failed"
            causes.any { it is CertificateException || it is SSLException } -> "secure_connection_failed"
            causes.any { it is SocketTimeoutException } -> "connection_timed_out"
            causes.any { it is ConnectException || it is UnknownHostException } -> "laptop_unreachable"
            causes.any { it.message == "Laptop rejected request (401)" } -> "pairing_rejected"
            causes.any { it.message == "Laptop rejected request (400)" } -> "pairing_unavailable"
            else -> "connection_failed"
        }
    }
    fun explanation(category: String): String = when (category) {
        "invalid_or_expired_code" -> "The pairing code is invalid or expired. Create a new code on the laptop."
        "secure_storage_failed" -> "The phone could not securely save the pairing. Try again with a new code."
        "secure_connection_failed" -> "The secure connection to the laptop failed. Create a new pairing code and try again."
        "connection_timed_out", "laptop_unreachable" -> "The laptop could not be reached. Check that remote access is running and both devices are on the same network."
        "pairing_rejected" -> "The laptop rejected the pairing code. Create a new code and check that both device clocks are correct."
        "pairing_unavailable" -> "The laptop could not finish pairing. Create a new code and try again."
        else -> "The connection failed. Check remote access and create a new pairing code."
    }
}
