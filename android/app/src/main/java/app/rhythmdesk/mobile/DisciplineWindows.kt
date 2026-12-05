package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class DisciplineRule(val id: String, val name: String, val start: LocalTime, val end: LocalTime, val strict: Boolean, val enabled: Boolean = true, val days: Set<Int> = emptySet(), val dates: Set<LocalDate> = emptySet()) {
    init { require(id.isNotBlank() && name.isNotBlank() && start != end && days.all { it in 0..6 }) }
}
data class DisciplineWindow(val rule: DisciplineRule, val key: String, val start: Long, val end: Long)

object DisciplineWindows {
    fun nextChange(rules: List<DisciplineRule>, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): Long? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val candidates = sortedSetOf<Long>()
        for (offset in -1..8) {
            val day = today.plusDays(offset.toLong())
            rules.filter { it.enabled }.forEach { rule ->
                val dayNumber = day.dayOfWeek.value % 7
                val eligible = if (rule.dates.isNotEmpty()) day in rule.dates else rule.days.isEmpty() || dayNumber in rule.days
                if (eligible) {
                    val endDay = if (rule.end < rule.start) day.plusDays(1) else day
                    candidates.add(day.atTime(rule.start).atZone(zone).toInstant().toEpochMilli())
                    candidates.add(endDay.atTime(rule.end).atZone(zone).toInstant().toEpochMilli())
                }
            }
        }
        rules.filter { it.enabled }.forEach { rule -> rule.dates.filter { it > today.plusDays(8) }.forEach { day ->
            val endDay = if (rule.end < rule.start) day.plusDays(1) else day
            candidates.add(day.atTime(rule.start).atZone(zone).toInstant().toEpochMilli())
            candidates.add(endDay.atTime(rule.end).atZone(zone).toInstant().toEpochMilli())
        } }
        dismissed.values.forEach { candidates.add(it) }
        val activeKey = active(rules, now, zone, dismissed)?.key
        return candidates.firstOrNull { it > now && active(rules, it, zone, dismissed)?.key != activeKey }
    }
    fun active(rules: List<DisciplineRule>, now: Long, zone: ZoneId, dismissed: Map<String, Long> = emptyMap()): DisciplineWindow? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return rules.filter { it.enabled }.flatMap { rule ->
            listOf(today, today.minusDays(1)).mapNotNull { day ->
                val dayNumber = day.dayOfWeek.value % 7
                if (rule.dates.isNotEmpty() && day !in rule.dates || rule.dates.isEmpty() && rule.days.isNotEmpty() && dayNumber !in rule.days) return@mapNotNull null
                val endDay = if (rule.end < rule.start) day.plusDays(1) else day
                val start = day.atTime(rule.start).atZone(zone).toInstant().toEpochMilli()
                val end = endDay.atTime(rule.end).atZone(zone).toInstant().toEpochMilli()
                val key = "${rule.id}:$day"
                if (now in start until end && (dismissed[key] ?: 0) <= now) DisciplineWindow(rule, key, start, end) else null
            }
        }.sortedWith(compareByDescending<DisciplineWindow> { it.rule.strict }.thenBy { it.start }.thenBy { it.rule.id }).firstOrNull()
    }
}
