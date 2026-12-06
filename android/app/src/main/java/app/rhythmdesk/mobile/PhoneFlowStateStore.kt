package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant

private fun completedBreaksJson(value: PhoneCompletedBreaks) = JSONObject().put("day", value.day.toString()).put("started", value.trackingStartedAt).put("long", value.long).put("mega", value.mega).put("short", value.short).put("work", value.countedWorkMs).put("activityStarted", value.activityTrackingStartedAt ?: JSONObject.NULL)
private fun parseCompletedBreaks(value: JSONObject) = PhoneCompletedBreaks(LocalDate.parse(value.getString("day")), value.getLong("started"), value.getInt("long"), value.getInt("mega"), value.optLong("short", 0), value.optLong("work", 0), if (!value.has("activityStarted") || value.isNull("activityStarted")) null else value.getLong("activityStarted"))

object PhoneFlowStateCodec {
    fun encode(state: PhoneFlowState): String = JSONObject()
        .put("version", 1)
        .put("schedule", JSONObject(ScheduleCodec.encode(listOf(state.schedule))))
        .put("index", state.index).put("remainingMs", state.remainingMs)
        .put("deadlineMs", state.deadlineMs ?: JSONObject.NULL)
        .put("waitingForNext", state.waitingForNext)
        .put("postponedPostureIndex", state.postponedPostureIndex ?: JSONObject.NULL)
        .put("usageDay", state.usageDay.toString()).put("shortSkips", state.shortSkips).put("origin", state.origin.name)
        .put("lastAccountingAt", state.lastAccountingAt ?: JSONObject.NULL).put("resumeAfterBreak", state.resumeAfterBreak)
        .put("holdSince", state.holdSince ?: JSONObject.NULL).put("holdOwners", org.json.JSONArray(state.holdOwners.sorted()))
        .put("completedBreaks", state.completedBreaks?.let { completedBreaksJson(it) } ?: JSONObject.NULL)
        .put("followedLaptopBreak", state.followedLaptopBreak ?: JSONObject.NULL)
        .put("manualRest", state.manualRest?.let { JSONObject().put("end", it.endAt).put("strict", it.strict).put("name", it.name) } ?: JSONObject.NULL)
        .put("shortPostpones", state.shortPostpones).put("transitionPostpones", state.transitionPostpones)
        .put("pendingShort", state.pendingShort?.let { JSONObject().put("index", it.index).put("until", it.until) } ?: JSONObject.NULL)
        .put("shortReturn", state.shortReturn?.let { JSONObject().put("index", it.index).put("remaining", it.remainingMs) } ?: JSONObject.NULL)
        .put("periodic", JSONObject().put("work", state.periodic.progress.workMs).put("short", state.periodic.progress.lastShortMs).put("long", state.periodic.progress.lastLongMs).put("mega", state.periodic.progress.lastMegaMs)
            .put("active", state.periodic.active?.name ?: JSONObject.NULL).put("end", state.periodic.endAt ?: JSONObject.NULL)
            .put("pending", state.periodic.pending?.name ?: JSONObject.NULL).put("pendingUntil", state.periodic.pendingUntil ?: JSONObject.NULL)
            .put("longSkips", state.periodic.longUsage.skipsToday).put("longPostpones", state.periodic.longUsage.postponesToday)
            .put("megaSkips", state.periodic.megaUsage.skipsToday).put("megaPostpones", state.periodic.megaUsage.postponesToday)
            .put("periodicShortSkips", state.periodic.shortUsage.skipsToday).put("periodicShortPostpones", state.periodic.shortUsage.postponesToday)).toString()

    fun decode(value: String): PhoneFlowState {
        val json = JSONObject(value)
        require(json.getInt("version") == 1) { "Unsupported phone flow state version" }
        val schedules = ScheduleCodec.decode(json.getJSONObject("schedule").toString())
        require(schedules.size == 1) { "Invalid flow schedule snapshot" }
        val data = json.optJSONObject("periodic")
        val periodic = if (data == null) PeriodicBreakState() else PeriodicBreakState(
            BreakProgressState(data.getLong("work"), data.getLong("short"), data.getLong("long"), data.getLong("mega")),
            if (data.isNull("active")) null else BreakKind.valueOf(data.getString("active")), if (data.isNull("end")) null else data.getLong("end"),
            if (data.isNull("pending")) null else BreakKind.valueOf(data.getString("pending")), if (data.isNull("pendingUntil")) null else data.getLong("pendingUntil"),
            BreakUsage(data.getInt("longSkips"), data.getInt("longPostpones")), BreakUsage(data.getInt("megaSkips"), data.getInt("megaPostpones")), BreakUsage(data.optInt("periodicShortSkips", 0), data.optInt("periodicShortPostpones", 0)))
        val owners = json.optJSONArray("holdOwners")?.let { array -> (0 until array.length()).map { array.getString(it) }.toSet() } ?: emptySet()
        return PhoneFlowState(schedules.single(), json.getInt("index"), json.getLong("remainingMs"),
            if (json.isNull("deadlineMs")) null else json.getLong("deadlineMs"), LocalDate.parse(json.getString("usageDay")), json.getInt("shortSkips"), RunOrigin.valueOf(json.optString("origin", RunOrigin.MANUAL.name)), periodic,
            if (!json.has("lastAccountingAt") || json.isNull("lastAccountingAt")) null else json.getLong("lastAccountingAt"), json.optBoolean("resumeAfterBreak", false),
            if (!json.has("holdSince") || json.isNull("holdSince")) null else json.getLong("holdSince"), owners, json.optInt("shortPostpones", 0),
            json.optJSONObject("pendingShort")?.let { PendingShortBreak(it.getInt("index"), it.getLong("until")) },
            json.optJSONObject("shortReturn")?.let { ShortBreakReturn(it.getInt("index"), it.getLong("remaining")) }, json.optInt("transitionPostpones", 0), json.optJSONObject("manualRest")?.let { PhoneManualRest(it.getLong("end"), it.getBoolean("strict"), it.optString("name", "Rest")) }, json.optJSONObject("completedBreaks")?.let { parseCompletedBreaks(it) }, if (json.isNull("followedLaptopBreak")) null else json.getString("followedLaptopBreak"), json.optBoolean("waitingForNext", false), if (!json.has("postponedPostureIndex") || json.isNull("postponedPostureIndex")) null else json.getInt("postponedPostureIndex"))
    }
}

class PhoneFlowStateStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_flow_state", Context.MODE_PRIVATE)
    fun load(): PhoneFlowState? = prefs.getString("state", null)?.let(PhoneFlowStateCodec::decode)
    fun save(state: PhoneFlowState?) {
        val edit = prefs.edit()
        if (state == null) edit.remove("state") else {
            edit.putString("state", PhoneFlowStateCodec.encode(state))
            if (state.origin != RunOrigin.STANDALONE_REST) state.completedBreaks?.let { edit.putString("completedBreaks", completedBreaksJson(it).toString()) }
            if (state.origin != RunOrigin.STANDALONE_REST) edit.putString("usageDay", state.usageDay.toString()).putInt("shortSkips", state.shortSkips).putInt("shortPostpones", state.shortPostpones)
                .putInt("longSkips", state.periodic.longUsage.skipsToday).putInt("longPostpones", state.periodic.longUsage.postponesToday)
                .putInt("megaSkips", state.periodic.megaUsage.skipsToday).putInt("megaPostpones", state.periodic.megaUsage.postponesToday).putInt("transitionPostpones", state.transitionPostpones)
                .putInt("periodicShortSkips", state.periodic.shortUsage.skipsToday).putInt("periodicShortPostpones", state.periodic.shortUsage.postponesToday)
        }
        check(edit.commit()) { "Could not save phone flow state." }
    }
    fun start(schedule: ScheduleDefinition, now: Long, zone: ZoneId): PhoneFlowState {
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        val sameDay = prefs.getString("usageDay", null) == day
        fun count(key: String) = if (sameDay) prefs.getInt(key, 0).coerceAtLeast(0) else 0
        val completed = prefs.getString("completedBreaks", null)?.let { runCatching { JSONObject(it).let { value -> parseCompletedBreaks(value) } }.getOrNull() }
            ?: PhoneCompletedBreaks(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), now)
        return PhoneFlowEngine.start(schedule, now, zone).copy(completedBreaks = completed, shortSkips = count("shortSkips"), shortPostpones = count("shortPostpones"), transitionPostpones = count("transitionPostpones"), periodic = PeriodicBreakState(longUsage = BreakUsage(count("longSkips"), count("longPostpones")), megaUsage = BreakUsage(count("megaSkips"), count("megaPostpones")), shortUsage = BreakUsage(count("periodicShortSkips"), count("periodicShortPostpones"))))
    }
}
