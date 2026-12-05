package app.rhythmdesk.mobile

import java.time.Instant
import java.time.ZoneId

/** The next time the desktop-compatible schedule selection may change. */
object ScheduleBoundaries {
    fun nextChange(schedules: List<WorkSchedule>, now: Long, zone: ZoneId): Long? {
        if (schedules.none { it.enabled && it.days.isNotEmpty() }) return null
        val startDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val candidates = sortedSetOf<Long>()
        // Include local midnight: the desktop resolver uses the current day for overnight schedules.
        for (offset in 0..8) {
            val date = startDay.plusDays(offset.toLong())
            candidates.add(date.atStartOfDay(zone).toInstant().toEpochMilli())
            schedules.filter { it.enabled }.forEach { schedule ->
                listOf(schedule.start, schedule.end).forEach { time ->
                    val local = date.atTime(time)
                    val offsets = zone.rules.getValidOffsets(local)
                    if (offsets.isEmpty()) candidates.add(local.atZone(zone).toInstant().toEpochMilli())
                    else offsets.forEach { candidates.add(local.toInstant(it).toEpochMilli()) }
                }
            }
        }
        var transition = zone.rules.nextTransition(Instant.ofEpochMilli(now))
        val horizon = startDay.plusDays(9).atStartOfDay(zone).toInstant()
        while (transition != null && transition.instant < horizon) {
            candidates.add(transition.instant.toEpochMilli())
            transition = zone.rules.nextTransition(transition.instant)
        }
        val active = WorkScheduleResolver.resolve(schedules, now, zone)?.id
        return candidates.firstOrNull { candidate -> candidate > now && WorkScheduleResolver.resolve(schedules, candidate, zone)?.id != active }
    }
}
