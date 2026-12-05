package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class RuleBasedScheduleTest {
    @Test fun ruleShortBreakInterruptsWorkAndResumesWithoutResettingTimer() {
        val options = BreakDefinition(true, 30, 2, true, false, 0, true, 1, setOf(5))
        val disabled = options.copy(enabled = false)
        val schedule = ScheduleDefinition("rule", "Work", true, (0..6).toSet(), LocalTime.of(0, 0), LocalTime.of(23, 59), 0, 0, ScheduleMode.RULE_BASED, RuleBasedSchedule.workCycle(60, 10, 30, 30), 60, 10, 30, 30, options, disabled, disabled, "Mega", 0, true, true, true, true, false, 3, setOf(2), true)
        val start = PhoneFlowEngine.start(schedule, 1000L, ZoneOffset.UTC)
        val due = PhoneSessionCoordinator.advance(start, 1000L + 30 * 60_000L, ZoneOffset.UTC)
        assertEquals(BreakKind.SHORT, due.periodic.active)
        assertTrue(PhoneProtectionPolicy.strictBreak(due, true))
        assertTrue(PeriodicBreakController.finish(due.periodic, schedule, 1000L + 30 * 60_000L) is PeriodicBreakResult.Denied)
        val finished = PhoneSessionCoordinator.advance(due, due.periodic.endAt!!, ZoneOffset.UTC)
        assertNull(finished.periodic.active)
        assertEquals(ActivityKind.SIT, finished.current.kind)
        assertEquals(30 * 60_000L, PhoneFlowEngine.remaining(finished, due.periodic.endAt!!))
    }
}
