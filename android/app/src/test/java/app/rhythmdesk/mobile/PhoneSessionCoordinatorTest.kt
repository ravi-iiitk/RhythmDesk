package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneSessionCoordinatorTest {
    private val zone = ZoneId.of("UTC")
    private val short = BreakDefinition(true, 30, 2, true, false, 0, false, 0, emptySet())
    private val long = BreakDefinition(true, 1, 2, true, false, 0, true, 1, setOf(2))
    private val mega = BreakDefinition(true, 2, 3, true, false, 0, false, 0, emptySet())
    private val schedule = ScheduleDefinition("w", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 300)), 19, 8, 30, 30, short, long, mega, "Mega", 0, true, true, true, true, false, 3, setOf(2), true)

    @Test fun dueBreakPausesAndThenRestoresRemainingActivity() {
        val started = PhoneFlowEngine.start(schedule, 0, zone)
        val active = PhoneSessionCoordinator.advance(started, 60_000, zone)
        assertEquals(BreakKind.LONG, active.periodic.active)
        assertTrue(active.paused)
        assertEquals(240_000, active.remainingMs)
        val during = PhoneSessionCoordinator.advance(active, 179_000, zone)
        assertEquals(60_000, during.periodic.progress.workMs)
        val done = PhoneSessionCoordinator.advance(during, 180_000, zone)
        assertNull(done.periodic.active)
        assertFalse(done.paused)
        assertEquals(240_000, PhoneFlowEngine.remaining(done, 180_000))
        assertEquals(60_000, done.periodic.progress.lastLongMs)
    }
    @Test fun pausedWorkDoesNotAccumulateOrStartBreak() {
        val paused = PhoneFlowEngine.pause(PhoneFlowEngine.start(schedule, 0, zone), 0, zone)
        val later = PhoneSessionCoordinator.advance(paused, 180_000, zone)
        assertEquals(0, later.periodic.progress.workMs)
        assertNull(later.periodic.active)
    }
    @Test fun savedStatePreservesActiveInterruption() {
        val active = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 60_000, zone)
        assertEquals(active, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(active)))
    }
    @Test fun postponingBreakRestoresActivityAndDoesNotImmediatelyRetrigger() {
        val active = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 60_000, zone)
        val delayed = (PeriodicBreakController.postpone(active.periodic, schedule, 2, 60_000) as PeriodicBreakResult.Applied).state
        val resumed = PhoneSessionCoordinator.resumeFlowAfterBreak(active, delayed, 60_000, zone)
        assertEquals(240_000, PhoneFlowEngine.remaining(resumed, 60_000))
        assertNull(PhoneSessionCoordinator.advance(resumed, 70_000, zone).periodic.active)
        assertEquals(BreakKind.MEGA, PhoneSessionCoordinator.advance(resumed, 120_000, zone).periodic.active)
    }
    @Test fun flowShortBreakIsSkippedWithinGapAfterLongBreak() {
        val flow = schedule.copy(steps = listOf(ActivityDefinition("sit", ActivityKind.SIT, 60), ActivityDefinition("short", ActivityKind.SHORT_BREAK, 30)), minimumBreakGapMinutes = 5, longBreak = long.copy(enabled = false), megaBreak = mega.copy(enabled = false))
        val started = PhoneFlowEngine.start(flow, 0, zone).copy(periodic = PeriodicBreakState(progress = BreakProgressState(60_000, lastLongMs = 60_000)))
        val result = PhoneSessionCoordinator.advance(started, 65_000, zone)
        assertEquals(ActivityKind.SIT, result.current.kind)
        assertEquals(55_000, PhoneFlowEngine.remaining(result, 65_000))
        assertEquals(125_000, result.periodic.progress.workMs)
        assertEquals(0, result.periodic.progress.lastShortMs)
    }
    @Test fun flowShortBreakRunsAfterMinimumGap() {
        val flow = schedule.copy(steps = listOf(ActivityDefinition("sit", ActivityKind.SIT, 60), ActivityDefinition("short", ActivityKind.SHORT_BREAK, 30)), minimumBreakGapMinutes = 5, longBreak = long.copy(enabled = false), megaBreak = mega.copy(enabled = false))
        val started = PhoneFlowEngine.start(flow, 0, zone).copy(periodic = PeriodicBreakState(progress = BreakProgressState(60_000, lastLongMs = 60_000)))
        val result = PhoneSessionCoordinator.advance(started, 305_000, zone)
        assertEquals(ActivityKind.SHORT_BREAK, result.current.kind)
        assertEquals(25_000, PhoneFlowEngine.remaining(result, 305_000))
    }
    @Test fun dueLongBreakTakesPriorityOverNextFlowShortBreak() {
        val flow = schedule.copy(steps = listOf(ActivityDefinition("sit", ActivityKind.SIT, 60), ActivityDefinition("short", ActivityKind.SHORT_BREAK, 30)), megaBreak = mega.copy(enabled = false))
        val result = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(flow, 0, zone), 60_000, zone)
        assertEquals(BreakKind.LONG, result.periodic.active)
        assertEquals(ActivityKind.SIT, result.current.kind)
    }
}
