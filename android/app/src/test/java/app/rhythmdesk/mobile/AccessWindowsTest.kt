package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class AccessWindowsTest {
    @Test fun onlyEligibleTimedEventsGrantAccess() {
        val start = "2026-12-05T10:00:00+05:30"; val end = "2026-12-05T11:00:00+05:30"
        val events = listOf(BusyEvent("busy", start, end), BusyEvent("free", start, end, free = true), BusyEvent("declined", start, end, declined = true), BusyEvent("cancelled", start, end, cancelled = true), BusyEvent("all-day", null, null), BusyEvent("no-zone", "2026-12-05T10:00:00", "2026-12-05T11:00:00"))
        val result = AccessWindows.fromEvents(events)
        assertEquals(1, result.size); assertEquals(setOf("busy"), result.single().ids)
    }
    @Test fun overlapsAndTouchingWindowsDoNotRelockBetweenEvents() {
        val result = AccessWindows.merge(listOf(AccessWindow(10, 20, setOf("a")), AccessWindow(20, 30, setOf("b")), AccessWindow(25, 40, setOf("c"))))
        assertEquals(1, result.size); assertEquals(setOf("a", "b", "c"), result.single().ids)
        assertNotNull(AccessWindows.active(result, 39)); assertNull(AccessWindows.active(result, 40))
    }
}
