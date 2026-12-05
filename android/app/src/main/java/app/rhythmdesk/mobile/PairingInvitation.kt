package app.rhythmdesk.mobile

import org.json.JSONObject

/** Pairing codes contain a secret; do not log, persist or include them in error messages. */
data class PairingInvitation(val pairing: LaptopPairing, val expiresAt: Long) {
    companion object {
        fun parse(text: String, now: Long): PairingInvitation {
            require(text.length <= 4096) { "Invalid pairing code." }
            val json = JSONObject(text)
            require(json.getInt("version") == 1) { "Unsupported pairing code." }
            val expiresAt = json.getLong("expiresAt")
            // Allow the same bounded clock skew accepted by the laptop's signed-request verifier.
            // The laptop remains authoritative and rejects invitations after its own expiry.
            require(expiresAt > now && expiresAt - now <= 180_000) { "Pairing code has expired or is invalid." }
            fun hex(value: String): ByteArray {
                require(value.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid pairing code." }
                return value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            }
            val pairing = LaptopPairing(json.getString("host"), json.getInt("port"), json.getString("deviceId"), hex(json.getString("secret")), hex(json.getString("fingerprint")))
            PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
            return PairingInvitation(pairing, expiresAt)
        }
    }
}
