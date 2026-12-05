package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class RemoteRequestSignerTest {
    @Test fun matchesDesktopSignatureForTheSameRequest() {
        val signature = RemoteRequestSigner.sign(ByteArray(32) { 7 }, "POST", "/v1/action", 100000, "cd".repeat(16), "ab".repeat(16), "{\"action\":\"pause\"}")
        assertEquals("152a4fd64266810fdc28bbbcacc33a99dd176ce7e160af44c9308f375f41ad31", signature)
    }
    @Test fun noncesAreDistinctAndShortSecretsAreRejected() {
        assertNotEquals(RemoteRequestSigner.newNonce(), RemoteRequestSigner.newNonce())
        assertThrows(IllegalArgumentException::class.java) { RemoteRequestSigner.sign(ByteArray(16), "POST", "/", 1, "cd".repeat(16), "ab".repeat(16), "{}") }
    }
}
