package app.rhythmdesk.mobile

import java.time.OffsetDateTime

/** Access windows do not change the fixed end of a Focus or Discipline session. */
data class AccessWindow(val start: Long, val end: Long, val ids: Set<String>) {
    init { require(end > start && ids.isNotEmpty()) }
}
data class BusyEvent(val id: String, val start: String?, val end: String?, val cancelled: Boolean = false, val free: Boolean = false, val declined: Boolean = false)

object AccessWindows {
    fun fromEvents(events: List<BusyEvent>): List<AccessWindow> = merge(events.mapNotNull { event ->
        if (event.id.isBlank() || event.cancelled || event.free || event.declined) return@mapNotNull null
        val start = runCatching { OffsetDateTime.parse(event.start).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
        val end = runCatching { OffsetDateTime.parse(event.end).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
        if (end <= start) null else AccessWindow(start, end, setOf(event.id))
    })

    fun merge(windows: List<AccessWindow>): List<AccessWindow> {
        val result = mutableListOf<AccessWindow>()
        for (window in windows.sortedWith(compareBy<AccessWindow> { it.start }.thenBy { it.end })) {
            val last = result.lastOrNull()
            if (last != null && window.start <= last.end) result[result.lastIndex] = AccessWindow(last.start, maxOf(last.end, window.end), last.ids + window.ids)
            else result.add(window)
        }
        return result
    }

    fun active(windows: List<AccessWindow>, now: Long): AccessWindow? = windows.firstOrNull { now >= it.start && now < it.end }
}
