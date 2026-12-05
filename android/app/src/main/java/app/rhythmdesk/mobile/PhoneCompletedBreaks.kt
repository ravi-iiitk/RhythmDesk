package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Today's counted work and natural completions; historical periods are not reconstructed. */
data class PhoneCompletedBreaks(val day: LocalDate, val trackingStartedAt: Long, val long: Int = 0, val mega: Int = 0, val short: Long = 0, val countedWorkMs: Long = 0, val activityTrackingStartedAt: Long? = null) {
    private fun onDay(date: LocalDate): PhoneCompletedBreaks? = when {
        date < day -> null
        date > day -> copy(day = date, long = 0, mega = 0, short = 0, countedWorkMs = 0)
        else -> this
    }
    fun record(kind: BreakKind, completedAt: Long, zone: ZoneId): PhoneCompletedBreaks {
        if (completedAt < trackingStartedAt || kind == BreakKind.SHORT) return this
        val target = onDay(Instant.ofEpochMilli(completedAt).atZone(zone).toLocalDate()) ?: return this
        return if (kind == BreakKind.LONG) target.copy(long = Math.addExact(target.long, 1)) else target.copy(mega = Math.addExact(target.mega, 1))
    }
    fun recordWork(workMs: Long, from: Long, zone: ZoneId): PhoneCompletedBreaks {
        if (activityTrackingStartedAt == null || from < activityTrackingStartedAt) return this
        val target = onDay(Instant.ofEpochMilli(from).atZone(zone).toLocalDate()) ?: return this
        return target.copy(countedWorkMs = Math.addExact(target.countedWorkMs, workMs))
    }
    fun recordShort(count: Long, completedAt: Long, zone: ZoneId): PhoneCompletedBreaks {
        if (count <= 0 || activityTrackingStartedAt == null || completedAt < activityTrackingStartedAt) return this
        val target = onDay(Instant.ofEpochMilli(completedAt).atZone(zone).toLocalDate()) ?: return this
        return target.copy(short = Math.addExact(target.short, count))
    }
    fun countsOn(day: LocalDate): Pair<Int, Int> = if (this.day == day) long to mega else 0 to 0
}
