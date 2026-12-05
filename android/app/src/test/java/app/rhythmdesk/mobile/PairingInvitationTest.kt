package app.rhythmdesk.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PairingInvitationTest {
    private fun code() = JSONObject().put("version", 1).put("host", "192.168.1.2").put("port", 8000).put("deviceId", "phone_1").put("expiresAt", 120_000).put("secret", "ab".repeat(32)).put("fingerprint", "cd".repeat(32))
    @Test fun validatesAndDecodesAValidInvitation() {
        val invitation = PairingInvitation.parse(code().toString(), 1)
        assertEquals("phone_1", invitation.pairing.deviceId)
        assertEquals(32, invitation.pairing.secret.size)
        assertEquals(32, invitation.pairing.certificateFingerprint.size)
    }
    @Test fun rejectsExpiredLongLivedAndInvalidCodes() {
        assertThrows(IllegalArgumentException::class.java) { PairingInvitation.parse(code().toString(), 120_000) }
        PairingInvitation.parse(code().put("expiresAt", 180_000).toString(), 0)
        assertThrows(IllegalArgumentException::class.java) { PairingInvitation.parse(code().put("expiresAt", 180_001).toString(), 0) }
        assertThrows(IllegalArgumentException::class.java) { PairingInvitation.parse(code().put("host", "example.com").toString(), 1) }
        assertThrows(IllegalArgumentException::class.java) { PairingInvitation.parse(code().put("secret", "abc").toString(), 1) }
    }
}
