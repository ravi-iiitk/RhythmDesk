package app.rhythmdesk.mobile

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import android.os.SystemClock

/** Broadcasts do not authenticate a laptop. A candidate must pass the pinned, signed status request. */
internal object LaptopDiscovery {
    private var lastAttempt = -60_000L
    fun candidate(message: String, host: String): Pair<String, Int>? {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 }) return null
        val bytes = parts.map { it.toInt() }
        if (!(bytes[0] == 10 || bytes[0] == 192 && bytes[1] == 168 || bytes[0] == 172 && bytes[1] in 16..31)) return null
        val port = message.removePrefix("RHYTHMDESK_REMOTE_V1:").takeIf { message.startsWith("RHYTHMDESK_REMOTE_V1:") }?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return host to port
    }

    @Synchronized fun recover(pairing: LaptopPairing, vault: PairingVault): String? {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttempt < 30_000) return null
        lastAttempt = now
        val candidates = mutableSetOf<Pair<String, Int>>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 350
            val query = "RHYTHMDESK_DISCOVER_V1".toByteArray(Charsets.US_ASCII)
            socket.send(DatagramPacket(query, query.size, InetAddress.getByName("255.255.255.255"), 48174))
            val deadline = SystemClock.elapsedRealtime() + 1400
            while (SystemClock.elapsedRealtime() < deadline && candidates.size < 4) {
                val packet = DatagramPacket(ByteArray(128), 128)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                candidate(String(packet.data, packet.offset, packet.length, Charsets.US_ASCII), packet.address.hostAddress ?: "")?.let { candidates.add(it) }
            }
        }
        for ((host, port) in candidates) {
            val response = runCatching { PinnedLaptopClient(host, port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint).request("GET", "/v1/status") }.getOrNull() ?: continue
            if (runCatching { org.json.JSONObject(response) }.isFailure) continue
            if (vault.updateAddress(pairing, host, port)) return response
        }
        return null
    }
}
