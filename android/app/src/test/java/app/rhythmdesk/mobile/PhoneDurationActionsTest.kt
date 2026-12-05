package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneDurationActionsTest {
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
    private val zone = ZoneId.of("UTC")
    @Test fun extendWorkAndStrictBreakByTwoMinutes() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        val work = (PhoneDurationActions.extend(state, 2) as PhoneFlowResult.Applied).state
        assertEquals(state.deadlineMs!! + 120_000, work.deadlineMs)
        val active = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 300_000))
        val extended = (PhoneDurationActions.extend(active, 2) as PhoneFlowResult.Applied).state
        assertEquals(420_000L, extended.periodic.endAt)
        assertEquals(active.deadlineMs, extended.deadlineMs)
    }
    @Test fun reduceOnlyRunningWorkWithAtLeastThirtySecondsRemaining() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        val result = (PhoneDurationActions.reduce(state, 2, 0) as PhoneFlowResult.Applied).state
        assertEquals(state.deadlineMs!! - 120_000, result.deadlineMs)
        assertTrue(PhoneDurationActions.reduce(state, 60, 0) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.reduce(state.copy(index = 1), 1, 0) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.reduce(state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 300_000)), 1, 0) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.reduce(PhoneTimerHold.acquire(state, "discipline", 0), 1, 0) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.reduce(PhoneFlowEngine.pause(state, 0, zone), 1, 0) is PhoneFlowResult.Denied)
    }
    @Test fun rejectPausedHeldTransitionAndInvalidDuration() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertTrue(PhoneDurationActions.extend(state, 0) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.extend(PhoneFlowEngine.pause(state, 0, zone), 2) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.extend(PhoneTimerHold.acquire(state, "discipline", 0), 2) is PhoneFlowResult.Denied)
        assertTrue(PhoneDurationActions.extend(state.copy(index = 1), 2) is PhoneFlowResult.Denied)
    }
}
