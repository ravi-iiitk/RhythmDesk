package app.rhythmdesk.mobile

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ScheduledFocusWindow(val window: DisciplineWindow, val mode: String)

/** Scheduled Focus is scoped to the active phone schedule, not to the laptop timer. */
object ScheduledFocusWindows {
    fun nextChange(schedule: ScheduleDefinition?, snapshot: JSONObject?, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): Long? {
        if (schedule == null) return null
        val rules = if (schedule.id.startsWith("laptop:")) laptopRules(snapshot, schedule.id).first else schedule.focusSessions.map { it.copy(id = "phone/${schedule.id}/${it.id}") }
        return DisciplineWindows.nextChange(rules, now, zone, dismissed)
    }
    fun activePhone(schedule: ScheduleDefinition?, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): ScheduledFocusWindow? {
        if (schedule == null || schedule.id.startsWith("laptop:")) return null
        val rules = schedule.focusSessions.map { it.copy(id = "phone/${schedule.id}/${it.id}") }
        val active = DisciplineWindows.active(rules, now, zone, dismissed) ?: return null
        return ScheduledFocusWindow(active, if (active.rule.strict) "strict" else "semi-strict")
    }
    fun active(snapshot: JSONObject?, activeScheduleId: String?, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): ScheduledFocusWindow? {
        val (rules, modes) = laptopRules(snapshot, activeScheduleId)
        val active = DisciplineWindows.active(rules, now, zone, dismissed) ?: return null
        return ScheduledFocusWindow(active, modes.getValue(active.rule.id))
    }
    private fun laptopRules(snapshot: JSONObject?, activeScheduleId: String?): Pair<List<DisciplineRule>, Map<String, String>> {
        if (snapshot == null || activeScheduleId == null || !activeScheduleId.startsWith("laptop:")) return emptyList<DisciplineRule>() to emptyMap()
        val id = activeScheduleId.removePrefix("laptop:")
        val schedules = snapshot.optJSONArray("schedules") ?: return emptyList<DisciplineRule>() to emptyMap()
        val schedule = (0 until schedules.length()).map { schedules.getJSONObject(it) }.firstOrNull { it.optString("id") == id && it.optBoolean("enabled") } ?: return emptyList<DisciplineRule>() to emptyMap()
        val sessions = schedule.optJSONArray("focusSessions") ?: return emptyList<DisciplineRule>() to emptyMap()
        val modes = mutableMapOf<String, String>()
        val rules = (0 until sessions.length()).mapNotNull { index ->
            runCatching {
                val item = sessions.getJSONObject(index)
                val mode = item.optString("mode", "strict")
                require(mode == "strict" || mode == "semi-strict")
                val key = "$id/${item.getString("id")}"
                val daysArray = item.optJSONArray("daysOfWeek")
                val datesArray = item.optJSONArray("dates")
                val days = daysArray?.let { days -> (0 until days.length()).map { days.getInt(it) }.toSet() } ?: emptySet()
                val dates = datesArray?.let { dates -> (0 until dates.length()).map { LocalDate.parse(dates.getString(it)) }.toSet() } ?: emptySet()
                val rule = DisciplineRule(key, item.getString("name"), LocalTime.parse(item.getString("startTime")), LocalTime.parse(item.getString("endTime")), mode == "strict", item.optBoolean("enabled", true), days, dates)
                modes[key] = mode
                rule
            }.getOrNull()
        }
        return rules to modes
    }
}
