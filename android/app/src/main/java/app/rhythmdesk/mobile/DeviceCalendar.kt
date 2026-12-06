package app.rhythmdesk.mobile

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract

data class PhoneCalendarEvent(val id: String, val account: String, val title: String, val start: Long, val end: Long, val allDay: Boolean, val free: Boolean, val declined: Boolean, val cancelled: Boolean) {
    fun isEligible(): Boolean = id.isNotBlank() && end > start && !allDay && !free && !declined && !cancelled
}
object PhoneCalendarAccess {
    fun active(events: List<PhoneCalendarEvent>, now: Long, validUntil: Long, permission: Boolean, selected: Set<String>): Boolean =
        permission && now <= validUntil && events.any { it.account in selected && it.isEligible() && now >= it.start && now < it.end }
}
/** Shared in-process snapshot keeps overlapping protection overlays in agreement. */
object PhoneCalendarSnapshots {
    // Leave time for the next five-minute read to finish without interrupting a meeting.
    internal const val MAX_AGE_MS = 6 * 60_000L
    private var events: List<PhoneCalendarEvent> = emptyList()
    private var validUntil = 0L
    private var requestStarted = Long.MIN_VALUE
    @Synchronized fun update(value: List<PhoneCalendarEvent>, startedAt: Long, completedAt: Long) {
        if (startedAt <= requestStarted) return
        requestStarted = startedAt
        events = value.toList()
        validUntil = completedAt + MAX_AGE_MS
    }
    @Synchronized fun clear(now: Long) { events = emptyList(); validUntil = 0; requestStarted = now }
    @Synchronized fun restrictTo(selected: Set<String>, now: Long) {
        events = events.filter { it.account in selected }
        requestStarted = maxOf(requestStarted, now)
    }
    @Synchronized fun active(now: Long, permission: Boolean, selected: Set<String>): Boolean = PhoneCalendarAccess.active(events, now, validUntil, permission, selected)
}

/** Reads calendars the user has already synced to Android; it never edits them. */
class DeviceCalendar(private val context: Context) {
    fun accounts(): List<String> {
        val result = mutableSetOf<String>()
        val columns = arrayOf(CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.Calendars.VISIBLE)
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) if (cursor.getString(1) == "com.google" && cursor.getInt(2) != 0) result.add(cursor.getString(0) ?: "Google account")
        }
        return result.sorted()
    }
    fun load(start: Long, end: Long): List<PhoneCalendarEvent> {
        require(end > start)
        val selected = SelectedCalendarAccounts(context).load()
        if (selected.isEmpty()) return emptyList()
        val accountByCalendar = mutableMapOf<Long, String>()
        val calendars = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.Calendars.VISIBLE)
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, calendars, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val account = cursor.getString(1) ?: continue
                if (cursor.getString(2) == "com.google" && cursor.getInt(3) != 0 && account in selected) accountByCalendar[cursor.getLong(0)] = account
            }
        }
        if (accountByCalendar.isEmpty()) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, start); ContentUris.appendId(it, end) }.build()
        val columns = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.CALENDAR_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.AVAILABILITY, CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.STATUS)
        val events = mutableListOf<PhoneCalendarEvent>()
        val selection = "${CalendarContract.Instances.CALENDAR_ID} IN (${accountByCalendar.keys.joinToString(",") { "?" }})"
        val args = accountByCalendar.keys.map(Long::toString).toTypedArray()
        context.contentResolver.query(uri, columns, selection, args, "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val account = accountByCalendar[cursor.getLong(1)] ?: continue
                val eventStart = cursor.getLong(3)
                val eventEnd = cursor.getLong(4)
                if (eventEnd <= eventStart) continue
                events.add(PhoneCalendarEvent("${cursor.getLong(1)}:${cursor.getLong(0)}:$eventStart", account, cursor.getString(2) ?: "Busy", eventStart, eventEnd, cursor.getInt(5) != 0, cursor.getInt(6) == CalendarContract.Events.AVAILABILITY_FREE, cursor.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED, cursor.getInt(8) == CalendarContract.Events.STATUS_CANCELED))
            }
        }
        return events
    }
}
