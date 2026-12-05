package app.rhythmdesk.mobile

import org.json.JSONObject

/** Call off the UI thread. Save the pairing only after the laptop confirms it. */
class PairingClient(private val vault: PairingVault) {
    fun connect(code: String, now: Long = System.currentTimeMillis()) {
        val invitation = PairingInvitation.parse(code, now)
        val p = invitation.pairing
        val response = PinnedLaptopClient(p.host, p.port, p.deviceId, p.secret, p.certificateFingerprint).request("POST", "/v1/pair", "{}")
        require(JSONObject(response).optBoolean("paired", false)) { "Laptop did not confirm pairing." }
        vault.save(p)
    }
}
