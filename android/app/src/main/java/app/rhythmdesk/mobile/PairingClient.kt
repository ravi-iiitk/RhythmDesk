package app.rhythmdesk.mobile

import org.json.JSONObject

class PairingFailure(val category: String) : Exception(category)

/** Call off the UI thread. Save the pairing only after the laptop confirms it. */
class PairingClient(private val vault: PairingVault) {
    fun connect(code: String, now: Long = System.currentTimeMillis()) {
        fun fail(stage: String, error: Throwable): Nothing {
            val category = PairingDiagnostics.category(error, stage)
            PairingDiagnostics.log("Pairing failed: stage=$stage category=$category types=${PairingDiagnostics.types(error)}", warning = true)
            throw PairingFailure(category)
        }
        PairingDiagnostics.log("Pairing started")
        val invitation = try { PairingInvitation.parse(code, now) } catch (error: Exception) { fail("parse", error) }
        val p = invitation.pairing
        PairingDiagnostics.log("Invitation validated; contacting laptop")
        val response = try { PinnedLaptopClient(p.host, p.port, p.deviceId, p.secret, p.certificateFingerprint).request("POST", "/v1/pair", "{}") } catch (error: Exception) { fail("request", error) }
        try { require(JSONObject(response).optBoolean("paired", false)) { "Laptop did not confirm pairing." } } catch (error: Exception) { fail("response", error) }
        try { vault.save(p) } catch (error: Exception) { fail("save", error) }
        PairingDiagnostics.log("Pairing confirmed and saved")
    }
}
