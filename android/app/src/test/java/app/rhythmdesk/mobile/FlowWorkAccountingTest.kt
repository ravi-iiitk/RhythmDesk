package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class FlowWorkAccountingTest {
    private val options = BreakDefinition(true, 30, 2, true, false, 0, false, 0, emptySet())
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("transition", ActivityKind.SIT_TO_STAND, 2), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5), ActivityDefinition("stand", ActivityKind.STAND, 8)), 19, 8, 30, 30, options, options, options, "Mega", 5, false, false, true, true, false, 3, setOf(2), true)
    private val zone = ZoneId.of("UTC")
    @Test fun countsOnlyConfiguredWorkAcrossManyCycles() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertEquals(18_000, FlowWorkAccounting.countedMs(state, 0, 25_000))
        assertEquals(36_000, FlowWorkAccounting.countedMs(state, 0, 50_000))
        assertEquals(46_000, FlowWorkAccounting.countedMs(state, 0, 60_000))
    }
    @Test fun honorsTransitionAndShortBreakFlags() {
        val state = PhoneFlowEngine.start(schedule.copy(transitionsCountAsWork = true, shortBreaksCountAsWork = true), 0, zone)
        assertEquals(25_000, FlowWorkAccounting.countedMs(state, 0, 25_000))
    }
    @Test fun tracksLastShortBreakWorkPositionAcrossCycles() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        val result = FlowWorkAccounting.account(state, 0, 60_000)
        assertEquals(46_000, result.workMs)
        assertEquals(28_000L, result.lastShortCompletionWorkMs)
        assertNull(FlowWorkAccounting.account(state, 0, 12_000).lastShortCompletionWorkMs)
    }
    @Test fun pauseAndManualNextActivityDoNotAccrueWork() {
        val start = PhoneFlowEngine.start(schedule.copy(autoStartNext = false), 0, zone)
        assertEquals(10_000, FlowWorkAccounting.countedMs(start, 0, 60_000))
        val paused = PhoneFlowEngine.pause(start, 4_000, zone)
        assertEquals(0, FlowWorkAccounting.countedMs(paused, 4_000, 60_000))
    }
    @Test fun rejectsUnreconciledIntervals() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertThrows(IllegalArgumentException::class.java) { FlowWorkAccounting.countedMs(state, 11_000, 20_000) }
    }
    @Test fun aPendingHigherBreakSuppressesFlowShortBreaks() {
        val state = PhoneFlowEngine.start(schedule, 0, zone).copy(periodic = PeriodicBreakState(pending = BreakKind.LONG, pendingUntil = 120_000))
        assertEquals(23_000, FlowWorkAccounting.countedMs(state, 0, 25_000))
        assertEquals(ActivityKind.SIT, PhoneFlowEngine.advance(state, 25_000, zone).current.kind)
        assertNull(FlowWorkAccounting.account(state, 0, 25_000).lastShortCompletionWorkMs)
    }
    @Test fun countsNaturalShortBreakCompletionsAcrossFastForwardedCycles() {
        val state = PhoneFlowEngine.start(schedule, 0, zone)
        assertEquals(0L, FlowWorkAccounting.account(state, 0, 16_999).shortCompletions)
        assertEquals(1L, FlowWorkAccounting.account(state, 0, 17_000).shortCompletions)
        assertEquals(4L, FlowWorkAccounting.account(state, 0, 100_000).shortCompletions)
        assertEquals(0L, FlowWorkAccounting.account(state, 0, 100_000, true).shortCompletions)
    }
    @Test fun countsMultipleShortBreaksAndDoesNotCountUnfinishedPausedBreak() {
        val twoBreaks = schedule.copy(steps = schedule.steps + ActivityDefinition("second", ActivityKind.SHORT_BREAK, 3))
        val state = PhoneFlowEngine.start(twoBreaks, 0, zone)
        assertEquals(4L, FlowWorkAccounting.account(state, 0, 56_000).shortCompletions)
        val paused = PhoneFlowEngine.pause(state, 12_000, zone)
        assertEquals(0L, FlowWorkAccounting.account(paused, 12_000, 60_000).shortCompletions)
    }
}
