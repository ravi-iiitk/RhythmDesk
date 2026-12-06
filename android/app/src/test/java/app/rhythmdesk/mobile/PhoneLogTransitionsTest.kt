package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneLogTransitionsTest {
    private val zone = ZoneId.of("UTC")
    private val policy = BreakDefinition(true, 30, 2, true, true, 1, false, 0, emptySet())
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5)), 19, 8, 30, 30, policy, policy, policy, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), true)
    private val state = PhoneFlowEngine.start(schedule, 1_000, zone)

    @Test fun logsObservedActivityAndBreakCompletions() {
        val next = PhoneFlowEngine.advance(state, 11_000, zone)
        assertEquals("Activities", PhoneLogTransitions.completed(state, next, 11_000)?.category)
        val afterBreak = PhoneFlowEngine.advance(next, 16_000, zone)
        assertEquals("Breaks", PhoneLogTransitions.completed(next, afterBreak, 16_000)?.category)
        val active = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 20_000))
        assertEquals("Long break completed", PhoneLogTransitions.completed(active, active.copy(periodic = PeriodicBreakState()), 20_000)?.text)
    }

    @Test fun doesNotInventCompletionsForHoldsEarlyActionsOrLateRecovery() {
        val next = PhoneFlowEngine.advance(state, 11_000, zone)
        assertNull(PhoneLogTransitions.completed(state, next, 10_999))
        assertNull(PhoneLogTransitions.completed(state, next, 20_000))
        assertNull(PhoneLogTransitions.completed(state.copy(holdSince = 5_000, holdOwners = setOf("discipline")), next, 11_000))
        val active = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 20_000))
        assertNull(PhoneLogTransitions.completed(active, active.copy(periodic = PeriodicBreakState()), 19_000))
    }
}
