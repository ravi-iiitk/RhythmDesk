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
        assertTrue(PhoneCalendarAccess.active(listOf(busy), 100, 200, true, setOf("account")))
        assertTrue(PhoneCalendarAccess.active(listOf(busy), 199, 200, true, setOf("account")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 200, 200, true, setOf("account")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 99, 200, true, setOf("account")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 150, 149, true, setOf("account")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 150, 200, false, setOf("account")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy.copy(free = true)), 150, 200, true, setOf("account")))
    }
    @Test fun olderConcurrentReadCannotReplaceNewerCalendarSnapshot() {
        PhoneCalendarSnapshots.clear(1)
        PhoneCalendarSnapshots.update(listOf(busy), 10, 11)
        PhoneCalendarSnapshots.update(emptyList(), 9, 12)
        assertTrue(PhoneCalendarSnapshots.active(150, true, setOf("account")))
        PhoneCalendarSnapshots.update(emptyList(), 20, 21)
        assertFalse(PhoneCalendarSnapshots.active(150, true, setOf("account")))
    }
    @Test fun meetingRemainsAvailableDuringNormalRefreshDelay() {
        val start = 1_000_000L
        val meeting = busy.copy(start = start, end = start + 60 * 60_000L)
        PhoneCalendarSnapshots.clear(start)
        PhoneCalendarSnapshots.update(listOf(meeting), start + 1, start + 2)
        assertTrue(PhoneCalendarSnapshots.active(start + 5 * 60_000L + 500, true, setOf("account")))
        assertFalse(PhoneCalendarSnapshots.active(start + PhoneCalendarSnapshots.MAX_AGE_MS + 3, true, setOf("account")))
        assertFalse(PhoneCalendarSnapshots.active(start + 5 * 60_000L, false, setOf("account")))
    }
    @Test fun onlySelectedAccountsCanProvideAccess() {
        val other = busy.copy(id = "other", account = "other")
        assertFalse(PhoneCalendarAccess.active(listOf(busy, other), 150, 200, true, emptySet()))
        assertTrue(PhoneCalendarAccess.active(listOf(busy, other), 150, 200, true, setOf("other")))
        assertFalse(PhoneCalendarAccess.active(listOf(busy), 150, 200, true, setOf("other")))
    }
    @Test fun removingAccountImmediatelyRemovesItsEventsAndRejectsOlderReads() {
        val start = 2_000_000L
        val meeting = busy.copy(start = start, end = start + 60_000)
        val other = meeting.copy(id = "other", account = "other")
        PhoneCalendarSnapshots.clear(start)
        PhoneCalendarSnapshots.update(listOf(meeting, other), start + 1, start + 2)
        PhoneCalendarSnapshots.restrictTo(setOf("other"), start + 10)
        PhoneCalendarSnapshots.update(listOf(meeting, other), start + 9, start + 11)
        assertFalse(PhoneCalendarSnapshots.active(start + 12, true, setOf("account")))
        assertTrue(PhoneCalendarSnapshots.active(start + 12, true, setOf("other")))
    }
}
