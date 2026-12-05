package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneDashboardActionsTest {
    private val zone = ZoneId.of("UTC")
    private val policy = BreakDefinition(true, 30, 2, true, true, 1, false, 0, emptySet())
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5), ActivityDefinition("stand", ActivityKind.STAND, 20)), 19, 8, 30, 30, policy, policy, policy, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), true)
    private val state = PhoneFlowEngine.start(schedule, 1_000, zone).copy(index = 2, remainingMs = 10_000, deadlineMs = 11_000, shortSkips = 1, shortPostpones = 2, transitionPostpones = 1, periodic = PeriodicBreakState(progress = BreakProgressState(50_000, 10_000, 20_000, 30_000), longUsage = BreakUsage(1, 2), megaUsage = BreakUsage(1, 1)))

    @Test fun resetSessionReturnsToFirstStepWithoutErasingAccountingOrLimits() {
        val reset = (PhoneDashboardActions.resetSession(state, 2_000, true) as PhoneFlowResult.Applied).state
        assertEquals(0, reset.index)
        assertEquals(12_000L, reset.deadlineMs)
        assertEquals(state.periodic, reset.periodic)
        assertEquals(state.shortSkips, reset.shortSkips)
        assertEquals(state.shortPostpones, reset.shortPostpones)
        assertEquals(state.transitionPostpones, reset.transitionPostpones)
        val paused = (PhoneDashboardActions.resetSession(state.copy(deadlineMs = null), 2_000, true) as PhoneFlowResult.Applied).state
        assertNull(paused.deadlineMs)
    }
    @Test fun resetLimitsKeepsWorkAndBreakProgress() {
        val reset = (PhoneDashboardActions.resetLimits(state, true) as PhoneFlowResult.Applied).state
        assertEquals(state.periodic.progress, reset.periodic.progress)
        assertEquals(BreakUsage(), reset.periodic.longUsage)
        assertEquals(BreakUsage(), reset.periodic.megaUsage)
        assertEquals(0, reset.shortSkips)
        assertEquals(0, reset.shortPostpones)
        assertEquals(0, reset.transitionPostpones)
    }
    @Test fun resetsCannotEraseCurrentOrPendingBreaksOrHolds() {
        val cases = listOf(state.copy(index = 1), state.copy(periodic = state.periodic.copy(active = BreakKind.LONG, endAt = 20_000)), state.copy(periodic = state.periodic.copy(pending = BreakKind.MEGA, pendingUntil = 20_000)), state.copy(holdSince = 1_000, holdOwners = setOf("discipline")))
        cases.forEach {
            assertTrue(PhoneDashboardActions.resetSession(it, 2_000, true) is PhoneFlowResult.Denied)
            assertTrue(PhoneDashboardActions.resetLimits(it, true) is PhoneFlowResult.Denied)
        }
    }
}
