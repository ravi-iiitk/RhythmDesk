package app.rhythmdesk.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

class PairingDiagnosticsTest {
    @Test fun classifiesFailuresWithoutExposingDetails() {
        assertEquals("invalid_or_expired_code", PairingDiagnostics.category(IllegalArgumentException("secret"), "parse"))
        assertEquals("connection_timed_out", PairingDiagnostics.category(SocketTimeoutException("secret"), "request"))
        assertEquals("secure_connection_failed", PairingDiagnostics.category(SSLHandshakeException("secret"), "request"))
        assertEquals("pairing_rejected", PairingDiagnostics.category(java.io.IOException("Laptop rejected request (401)"), "request"))
        assertEquals("secure_storage_failed", PairingDiagnostics.category(Exception("secret"), "save"))
    }
}
