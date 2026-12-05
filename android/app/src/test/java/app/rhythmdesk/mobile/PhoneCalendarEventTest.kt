package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneCalendarEventTest {
    private val busy = PhoneCalendarEvent("1:2:3", "account", "Interview", 100, 200, false, false, false, false)
    @Test fun onlyTimedBusyNonDeclinedNonCancelledEventsQualify() {
        assertTrue(busy.isEligible())
        assertFalse(busy.copy(allDay = true).isEligible())
        assertFalse(busy.copy(free = true).isEligible())
        assertFalse(busy.copy(declined = true).isEligible())
        assertFalse(busy.copy(cancelled = true).isEligible())
        assertFalse(busy.copy(end = 100).isEligible())
        assertFalse(busy.copy(id = "").isEligible())
    }
    @Test fun grantsAccessOnlyDuringEventWithFreshSnapshotAndPermission() {
        assertTrue(PhoneCalendarAccess.active(listOf(busy), 100, 200, true))
        assertTrue(PhoneCalendarAccess.active(listOf(busy), 199, 200, true))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 200, 200, true))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 99, 200, true))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 150, 149, true))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 150, 200, false))
        assertFalse(PhoneCalendarAccess.active(listOf(busy.copy(free = true)), 150, 200, true))
    }
    @Test fun olderConcurrentReadCannotReplaceNewerCalendarSnapshot() {
        PhoneCalendarSnapshots.clear(1)
        PhoneCalendarSnapshots.update(listOf(busy), 10, 11)
        PhoneCalendarSnapshots.update(emptyList(), 9, 12)
        assertTrue(PhoneCalendarSnapshots.active(150, true))
        PhoneCalendarSnapshots.update(emptyList(), 20, 21)
        assertFalse(PhoneCalendarSnapshots.active(150, true))
    }
    @Test fun meetingRemainsAvailableDuringNormalRefreshDelay() {
        val start = 1_000_000L
        val meeting = busy.copy(start = start, end = start + 60 * 60_000L)
        PhoneCalendarSnapshots.clear(start)
        PhoneCalendarSnapshots.update(listOf(meeting), start + 1, start + 2)
        assertTrue(PhoneCalendarSnapshots.active(start + 5 * 60_000L + 500, true))
        assertFalse(PhoneCalendarSnapshots.active(start + PhoneCalendarSnapshots.MAX_AGE_MS + 3, true))
        assertFalse(PhoneCalendarSnapshots.active(start + 5 * 60_000L, false))
    }
}
