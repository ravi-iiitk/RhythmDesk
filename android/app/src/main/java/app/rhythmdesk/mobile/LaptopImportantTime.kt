package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject

/** Receives only the active access deadline from an authenticated paired laptop. */
object LaptopImportantTime {
    const val REFRESH_INTERVAL_MS = 10_000L
    private var until = 0L
    private var latestCompletedRequest = Long.MIN_VALUE

    @Synchronized internal fun accept(requestStarted: Long, deadline: Long?, now: Long) {
        if (requestStarted < latestCompletedRequest) return
        latestCompletedRequest = requestStarted
        until = deadline?.takeIf { it > now && it <= now + 24 * 60 * 60_000L } ?: 0
    }

    @Synchronized internal fun active(now: Long, bothEnabled: Boolean): Boolean = bothEnabled && now < until

    /** Call on an IO thread. A temporary connection failure does not interrupt an ongoing event. */
    fun refresh(context: Context) {
        val started = System.nanoTime()
        if (DeviceModeStore(context).load() != DeviceMode.BOTH) { accept(started, null, System.currentTimeMillis()); return }
        val pairing = runCatching { PairingVault(context).load() }.getOrNull()
        if (pairing == null) { accept(started, null, System.currentTimeMillis()); return }
        val response = runCatching {
            val client = PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
            JSONObject(client.request("GET", "/v1/status"))
        }.getOrNull() ?: return
        val deadline = if (response.isNull("importantUntil")) null else response.optLong("importantUntil", 0)
        accept(started, deadline, System.currentTimeMillis())
    }
}
