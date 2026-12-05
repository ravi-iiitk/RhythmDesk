package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneWakeTimesTest {
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
    @Test fun findsNextActivityAndPendingBreakButDoesNotWakePausedOrHeldTimers() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertEquals(19 * 60_000L, PhoneWakeTimes.next(state, 0))
        val pending = state.copy(periodic = PeriodicBreakState(pending = BreakKind.LONG, pendingUntil = 120_000))
        assertEquals(120_000L, PhoneWakeTimes.next(pending, 0))
        assertNull(PhoneWakeTimes.next(PhoneFlowEngine.pause(state, 0, zone), 0))
        assertNull(PhoneWakeTimes.next(PhoneTimerHold.acquire(state, "discipline", 0), 0))
        assertEquals(60_000L, PhoneWakeTimes.next(state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 60_000)), 0))
    }
}
