package app.rhythmdesk.mobile

import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class PeriodicBreakControllerTest {
    private val short = BreakDefinition(true, 30, 2, true, false, 0, false, 0, emptySet())
    private val long = BreakDefinition(true, 90, 7, true, true, 1, true, 1, setOf(5))
    private val mega = BreakDefinition(true, 180, 15, true, true, 1, true, 1, setOf(5))
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 60)), 19, 8, 30, 30, short, long, mega, "Mega", 5, true, true, true, true, false, 3, setOf(2), true)
    @Test fun longBreakWaitsForMinimumGapAndCannotEndStrictEarly() {
        val progress = BreakProgressState(90 * 60_000L, lastShortMs = 88 * 60_000L)
        val gap = PeriodicBreakState(progress)
        assertNull(PeriodicBreakController.beginDue(gap, schedule, 0, true).active)
        val ready = PeriodicBreakController.recordWork(gap, 3 * 60_000L)
        val active = PeriodicBreakController.beginDue(ready, schedule, 1000, true)
        assertEquals(BreakKind.LONG, active.active)
        assertTrue(PeriodicBreakController.finish(active, schedule, 1001) is PeriodicBreakResult.Denied)
        assertTrue(PeriodicBreakController.finish(active, schedule, active.endAt!!) is PeriodicBreakResult.Applied)
    }
    @Test fun megaWinsAndCompletionResetsLongCountdown() {
        val active = PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(180 * 60_000L)), schedule, 0, true)
        assertEquals(BreakKind.MEGA, active.active)
        val finished = (PeriodicBreakController.finish(active, schedule, active.endAt!!) as PeriodicBreakResult.Applied).state
        assertEquals(finished.progress.workMs, finished.progress.lastLongMs)
        assertEquals(finished.progress.workMs, finished.progress.lastMegaMs)
    }
    @Test fun postponementAndSkipHaveSeparateLimits() {
        val active = PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(90 * 60_000L)), schedule, 1000, true)
        val delayed = (PeriodicBreakController.postpone(active, schedule, 2, 1000) as PeriodicBreakResult.Applied).state
        assertNull(PeriodicBreakController.beginDue(delayed, schedule, delayed.pendingUntil!! - 1, true).active)
        val again = PeriodicBreakController.beginDue(delayed, schedule, delayed.pendingUntil!!, true)
        assertTrue(PeriodicBreakController.postpone(again, schedule, 5, again.endAt!!) is PeriodicBreakResult.Denied)
        val skipped = (PeriodicBreakController.skip(again, schedule) as PeriodicBreakResult.Applied).state
        assertEquals(1, skipped.longUsage.skipsToday)
        assertEquals(1, skipped.longUsage.postponesToday)
        assertNull(PeriodicBreakController.beginDue(skipped, schedule, 500_000, true).active)
    }
    @Test fun megaReplacesPostponedLongWhenDue() {
        val active = PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(90 * 60_000L)), schedule, 1000, true)
        val delayed = (PeriodicBreakController.postpone(active, schedule, 5, 1000) as PeriodicBreakResult.Applied).state
        val due = PeriodicBreakController.recordWork(delayed, 90 * 60_000L)
        assertEquals(BreakKind.MEGA, PeriodicBreakController.beginDue(due, schedule, 2000, true).active)
    }
    @Test fun ruleBasedShortBreakHonorsStrictSkipAndPostponeLimits() {
        val rule = schedule.copy(mode = ScheduleMode.RULE_BASED, shortBreak = short.copy(allowSkip = true, maxSkips = 1, allowPostpone = true, maxPostpones = 1, postponeMinutes = setOf(5)))
        val active = PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(30 * 60_000L)), rule, 1000, true)
        assertEquals(BreakKind.SHORT, active.active)
        assertTrue(PeriodicBreakController.finish(active, rule, 1001) is PeriodicBreakResult.Denied)
        val deferred = (PeriodicBreakController.postpone(active, rule, 5, 1000) as PeriodicBreakResult.Applied).state
        assertEquals(1, deferred.shortUsage.postponesToday)
        val resumed = PeriodicBreakController.beginDue(deferred, rule, deferred.pendingUntil!!, true)
        assertTrue(PeriodicBreakController.postpone(resumed, rule, 5, resumed.endAt!!) is PeriodicBreakResult.Denied)
        val skipped = (PeriodicBreakController.skip(resumed, rule) as PeriodicBreakResult.Applied).state
        assertEquals(1, skipped.shortUsage.skipsToday)
    }
    @Test fun flowModeStillDoesNotTriggerPeriodicShortBreaks() {
        assertNull(PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(30 * 60_000L)), schedule, 1000, true).active)
    }
}
