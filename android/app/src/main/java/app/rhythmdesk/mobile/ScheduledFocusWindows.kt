package app.rhythmdesk.mobile

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ScheduledFocusWindow(val window: DisciplineWindow, val mode: String)

/** Scheduled Focus is scoped to the active phone schedule, not to the laptop timer. */
object ScheduledFocusWindows {
    fun active(snapshot: JSONObject?, activeScheduleId: String?, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): ScheduledFocusWindow? {
        if (snapshot == null || activeScheduleId == null || !activeScheduleId.startsWith("laptop:")) return null
        val id = activeScheduleId.removePrefix("laptop:")
        val schedules = snapshot.optJSONArray("schedules") ?: return null
        val schedule = (0 until schedules.length()).map { schedules.getJSONObject(it) }.firstOrNull { it.optString("id") == id && it.optBoolean("enabled") } ?: return null
        val sessions = schedule.optJSONArray("focusSessions") ?: return null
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
        val active = DisciplineWindows.active(rules, now, zone, dismissed) ?: return null
        return ScheduledFocusWindow(active, modes.getValue(active.rule.id))
    }
}
