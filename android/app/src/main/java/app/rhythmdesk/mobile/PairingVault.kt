package app.rhythmdesk.mobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Pairing material is private to the app and encrypted with an Android Keystore key. */
data class LaptopPairing(val host: String, val port: Int, val deviceId: String, val secret: ByteArray, val certificateFingerprint: ByteArray)

class PairingVault(context: Context) {
    private companion object { val lock = Any() }
    private val appContext = context.applicationContext
    private val preferences = context.applicationContext.getSharedPreferences("paired_laptop", Context.MODE_PRIVATE)
    private val discipline = LaptopDisciplineStore(context)
    private val alias = "rhythmdesk-pairing-v1"

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null || !create) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return generator.generateKey()
    }
    private fun write(pairing: LaptopPairing) {
        // Validate inputs using the same restrictions as the actual connection.
        PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
        val json = JSONObject().put("host", pairing.host).put("port", pairing.port).put("deviceId", pairing.deviceId)
            .put("secret", Base64.encodeToString(pairing.secret, Base64.NO_WRAP))
            .put("fingerprint", Base64.encodeToString(pairing.certificateFingerprint, Base64.NO_WRAP)).toString()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(ciphertext, Base64.NO_WRAP)).commit()) { "Could not save paired laptop." }
    }
    fun save(pairing: LaptopPairing) = synchronized(lock) {
        write(pairing)
        discipline.save(null)
        LaptopImportantTime.clearSaved(appContext)
    }
    fun load(): LaptopPairing? = synchronized(lock) { loadLocked() }
    private fun loadLocked(): LaptopPairing? {
        val data = preferences.getString("data", null) ?: return null
        val iv = preferences.getString("iv", null) ?: error("Paired laptop data is incomplete.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false) ?: error("Paired laptop key is unavailable."), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        val json = JSONObject(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)).toString(Charsets.UTF_8))
        val pairing = LaptopPairing(json.getString("host"), json.getInt("port"), json.getString("deviceId"), Base64.decode(json.getString("secret"), Base64.NO_WRAP), Base64.decode(json.getString("fingerprint"), Base64.NO_WRAP))
        PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
        return pairing
    }
    fun updateAddress(expected: LaptopPairing, host: String, port: Int): Boolean = synchronized(lock) {
        val current = loadLocked() ?: return@synchronized false
        if (current.deviceId != expected.deviceId || !java.security.MessageDigest.isEqual(current.secret, expected.secret) || !java.security.MessageDigest.isEqual(current.certificateFingerprint, expected.certificateFingerprint)) return@synchronized false
        write(current.copy(host = host, port = port))
        true
    }
    fun clear() = synchronized(lock) { check(preferences.edit().clear().commit()) { "Could not remove paired laptop." }; discipline.save(null); LaptopImportantTime.clearSaved(appContext) }
}
