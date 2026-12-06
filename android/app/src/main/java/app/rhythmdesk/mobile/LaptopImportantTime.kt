package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject

/** Receives only the active access deadline from an authenticated paired laptop. */
object LaptopImportantTime {
    const val REFRESH_INTERVAL_MS = 10_000L
    private var until = 0L
    private var latestCompletedRequest = Long.MIN_VALUE
    private var timerSnapshot: LaptopTimerSnapshot? = null
    data class LiveStatus(val receivedAt: Long, val connected: Boolean, val discipline: String?, val focus: String?, val paused: Boolean, val phase: String)
    private var liveStatus: LiveStatus? = null

    @Synchronized fun restore(context: Context) {
        val now = System.currentTimeMillis()
        val saved = context.applicationContext.getSharedPreferences("laptop_important_time", Context.MODE_PRIVATE).getLong("until", 0)
        if (until == 0L && saved > now && saved <= now + 24 * 60 * 60_000L) until = saved
    }

    @Synchronized fun clearSaved(context: Context) {
        until = 0
        timerSnapshot = null
        liveStatus = null
        latestCompletedRequest = System.nanoTime()
        context.applicationContext.getSharedPreferences("laptop_important_time", Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Synchronized fun timer(): LaptopTimerSnapshot? = timerSnapshot
    @Synchronized fun status(): LiveStatus? = liveStatus

    internal fun parseTimer(response: JSONObject, now: Long): LaptopTimerSnapshot? {
        val id = response.optString("scheduleId", "")
        val phase = response.optString("phase", "")
        val remaining = response.optLong("remainingMs", -1)
        return if (id.isNotBlank() && phase.isNotBlank() && remaining in 1..86_400_000 && response.has("paused"))
            LaptopTimerSnapshot(id, phase, if (response.has("flowStepIndex")) response.optInt("flowStepIndex", -1) else null, remaining, response.optBoolean("paused") || response.optBoolean("waitingNext"), now, response.optLong("phaseStartedAt", 0), response.optBoolean("flowStale"), if (response.has("flowStepId")) response.optString("flowStepId") else null, if (response.has("flowStepDurationSeconds")) response.optInt("flowStepDurationSeconds", -1) else null) else null
    }
    @Synchronized private fun acceptTimer(requestStarted: Long, response: JSONObject, now: Long) {
        if (requestStarted < latestCompletedRequest) return
        timerSnapshot = parseTimer(response, now)
    }
    @Synchronized private fun acceptDiscipline(context: Context, requestStarted: Long, response: JSONObject, now: Long) {
        if (requestStarted < latestCompletedRequest || !response.has("disciplineActive")) return
        val store = LaptopDisciplineStore(context)
        val previous = store.load(now)
        val next = if (!response.optBoolean("disciplineActive")) null else LaptopDisciplineStore.parse(response, now) ?: return
        if (previous != next) { store.save(next); runCatching { ScheduleWake(context).refresh() } }
    }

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
        val vault = PairingVault(context)
        val response = runCatching {
            val client = PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
            JSONObject(client.request("GET", "/v1/status"))
        }.getOrNull() ?: runCatching { LaptopDiscovery.recover(pairing, vault)?.let(::JSONObject) }.getOrNull()
        if (response == null) {
            synchronized(this) { if (started >= latestCompletedRequest) { latestCompletedRequest = started; liveStatus = liveStatus?.copy(connected = false) ?: LiveStatus(System.currentTimeMillis(), false, null, null, false, "") } }
            return
        }
        val deadline = if (response.isNull("importantUntil")) null else response.optLong("importantUntil", 0)
        accept(started, deadline, System.currentTimeMillis())
        synchronized(this) {
            if (started == latestCompletedRequest) {
                fun label(key: String, fallback: String) = response.optString(key).takeUnless { it.isBlank() || it == "null" } ?: fallback
                liveStatus = LiveStatus(System.currentTimeMillis(), true, if (response.optBoolean("disciplineActive")) label("disciplineName", "Discipline") else null, if (response.optBoolean("focusActive")) label("focusName", "Focus") else null, response.optBoolean("paused"), response.optString("phase"))
                context.applicationContext.getSharedPreferences("laptop_important_time", Context.MODE_PRIVATE).edit().putLong("until", until).apply()
            }
        }
        acceptTimer(started, response, System.currentTimeMillis())
        acceptDiscipline(context, started, response, System.currentTimeMillis())
    }
}
