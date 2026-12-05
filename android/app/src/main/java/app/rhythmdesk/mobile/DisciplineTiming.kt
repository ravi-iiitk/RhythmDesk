package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.temporal.ChronoUnit

data class DisciplineTiming(val minutes: Long, val nextDay: Boolean)
fun disciplineTiming(start: String, end: String): DisciplineTiming? {
    val from = runCatching { LocalTime.parse(start.trim()) }.getOrNull() ?: return null
    val to = runCatching { LocalTime.parse(end.trim()) }.getOrNull() ?: return null
    if (from == to) return null
    val nextDay = to < from
    return DisciplineTiming(ChronoUnit.MINUTES.between(from, to) + if (nextDay) 1440 else 0, nextDay)
}
