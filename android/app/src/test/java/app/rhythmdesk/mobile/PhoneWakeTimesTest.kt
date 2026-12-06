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
    @Test fun wakesForLongAndMegaBreakThresholdsBeforeTheActivityEnds() {
        val initial = PhoneFlowEngine.start(schedule, 1000, zone)
        val work = initial.periodic.progress.workMs
        val longDueSoon = initial.copy(periodic = initial.periodic.copy(progress = initial.periodic.progress.copy(lastLongMs = work, lastMegaMs = work)), schedule = schedule.copy(longBreak = schedule.longBreak.copy(enabled = true, intervalMinutes = 3), megaBreak = schedule.megaBreak.copy(enabled = true, intervalMinutes = 2)))
        assertEquals(121_000L, PhoneWakeTimes.next(longDueSoon, 1000))
        assertNull(PhoneWakeTimes.next(PhoneTimerHold.acquire(longDueSoon, "laptop-offline", 1000), 1000))
    }
    @Test fun overdueDeadlinesWakeForRecoveryAndOverduePendingDoesNotSpin() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertEquals(2_001_000L, PhoneWakeTimes.next(state, 2_000_000))
        val active = state.copy(deadlineMs = null, periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 60_000))
        assertEquals(121_000L, PhoneWakeTimes.next(active, 120_000))
        val rest = (PhoneManualRestActions.start(state, 1, false, 0, true) as PhoneFlowResult.Applied).state
        assertEquals(121_000L, PhoneWakeTimes.next(rest, 120_000))
        val pending = state.copy(deadlineMs = 2_000_000, periodic = PeriodicBreakState(pending = BreakKind.LONG, pendingUntil = 60_000))
        assertEquals(180_000L, PhoneWakeTimes.next(pending, 120_000))
    }
    @Test fun workThresholdUsesLastAccountingTimeAfterServiceStops() {
        val state = PhoneFlowEngine.start(schedule.copy(longBreak = schedule.longBreak.copy(enabled = true, intervalMinutes = 3)), 1_000, zone)
        assertEquals(181_000L, PhoneWakeTimes.next(state, 100_000))
        assertEquals(201_000L, PhoneWakeTimes.next(state, 200_000))
    }
}
