package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneBreakPreviewTest {
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
    @Test fun estimatesRemainingFlowUntilShortBreak() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertEquals(27 * 60_000L, PhoneBreakPreview.nextShortMs(state, 60_000L))
    }
    @Test fun avoidsFalseEstimatesForInterruptionsOrManualAdvance() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertNull(PhoneBreakPreview.nextShortMs(PhoneFlowEngine.pause(state, 1_000, zone), 1_000))
        assertNull(PhoneBreakPreview.nextShortMs(state.copy(schedule = schedule.copy(autoStartNext = false)), 0))
        assertNull(PhoneBreakPreview.nextShortMs(state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 300_000)), 0))
        assertNull(PhoneBreakPreview.nextShortMs(state.copy(index = 4), 0))
    }
    @Test fun ruleBasedEstimateUsesCountedWorkAndHonorsDisabledBreaks() {
        val rules = schedule.copy(mode = ScheduleMode.RULE_BASED, shortBreak = schedule.shortBreak.copy(enabled = true, intervalMinutes = 30))
        val state = PhoneFlowEngine.start(rules, 0, zone).copy(periodic = PeriodicBreakState(progress = BreakProgressState(workMs = 12 * 60_000L, lastShortMs = 2 * 60_000L)))
        assertEquals(20 * 60_000L, PhoneBreakPreview.nextShortMs(state, 0))
        assertNull(PhoneBreakPreview.nextShortMs(state.copy(schedule = rules.copy(shortBreak = rules.shortBreak.copy(enabled = false))), 0))
    }
}
