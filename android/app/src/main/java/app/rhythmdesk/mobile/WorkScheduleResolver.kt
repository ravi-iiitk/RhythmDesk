package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

data class WorkSchedule(
    val id: String,
    val name: String,
    val days: Set<Int>,
    val start: LocalTime,
    val end: LocalTime,
    val priority: Int,
    val createdAt: Long,
    val enabled: Boolean = true,
) {
    init { require(id.isNotBlank() && name.isNotBlank() && start != end && days.all { it in 0..6 }) }
}

/** Desktop currently checks activeDays against the current local day, including overnight ranges. */
object WorkScheduleResolver {
    fun resolve(schedules: List<WorkSchedule>, now: Long, zone: ZoneId): WorkSchedule? {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val day = local.dayOfWeek.value % 7
        val time = local.toLocalTime()
        return schedules.filter { schedule ->
            schedule.enabled && day in schedule.days && if (schedule.end > schedule.start) time >= schedule.start && time < schedule.end else time >= schedule.start || time < schedule.end
        }.sortedWith(compareByDescending<WorkSchedule> { it.priority }.thenBy { it.createdAt }).firstOrNull()
    }
}
