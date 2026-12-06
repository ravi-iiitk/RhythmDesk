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

    @Test fun resetSessionReturnsToFirstStepAndClearsBreakProgressButNotLimits() {
        val reset = (PhoneDashboardActions.resetSession(state, 2_000, true) as PhoneFlowResult.Applied).state
        assertEquals(0, reset.index)
        assertEquals(12_000L, reset.deadlineMs)
        assertEquals(BreakProgressState(0), reset.periodic.progress)
        assertEquals(state.periodic.longUsage, reset.periodic.longUsage)
        assertEquals(state.shortSkips, reset.shortSkips)
        assertEquals(state.shortPostpones, reset.shortPostpones)
        assertEquals(state.transitionPostpones, reset.transitionPostpones)
        val paused = (PhoneDashboardActions.resetSession(state.copy(deadlineMs = null), 2_000, true) as PhoneFlowResult.Applied).state
        assertEquals(12_000L, paused.deadlineMs)
    }
    @Test fun namedRestIsSavedAndDefaultsWhenNameIsBlank() {
        val rest = (PhoneManualRestActions.start(state, 5, false, 2_000, true, "  Interview break  ") as PhoneFlowResult.Applied).state
        assertEquals("Interview break", rest.manualRest!!.name)
        assertEquals("Interview break", PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(rest)).manualRest!!.name)
        val blank = (PhoneManualRestActions.start(state, 5, false, 2_000, true, " ") as PhoneFlowResult.Applied).state
        assertEquals("Rest", blank.manualRest!!.name)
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
    @Test fun startsPostponedLongBreakOnlyAfterMinimumGap() {
        val pending = state.copy(periodic = state.periodic.copy(pending = BreakKind.LONG, pendingUntil = 500_000))
        assertTrue(PhoneDashboardActions.startPending(pending, 2_000, zone, true) is PhoneFlowResult.Denied)
        val ready = pending.copy(periodic = pending.periodic.copy(progress = pending.periodic.progress.copy(workMs = 400_000)))
        val result = (PhoneDashboardActions.startPending(ready, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertEquals(BreakKind.LONG, result.periodic.active)
        assertNull(result.periodic.pending)
        assertEquals(122_000L, result.periodic.endAt)
        assertTrue(result.resumeAfterBreak)
        assertEquals(ready.periodic.longUsage, result.periodic.longUsage)
        assertTrue(PhoneDashboardActions.startPending(ready.copy(holdSince = 1000, holdOwners = setOf("discipline")), 2_000, zone, true) is PhoneFlowResult.Denied)
    }
    @Test fun startsPostponedFlowBreakAndRestoresInterruptedWorkAfterwards() {
        val ready = state.copy(pendingShort = PendingShortBreak(1, 500_000), periodic = state.periodic.copy(progress = state.periodic.progress.copy(workMs = 400_000)))
        val result = (PhoneDashboardActions.startPending(ready, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertEquals(ActivityKind.SHORT_BREAK, result.current.kind)
        assertEquals(ShortBreakReturn(2, 9_000), result.shortReturn)
        assertEquals(7_000L, result.deadlineMs)
        assertNull(result.pendingShort)
    }
    @Test fun applyingOrderPreservesAccountingAndRejectsOtherScheduleEdits() {
        val saved = schedule.copy(steps = listOf(schedule.steps[2], schedule.steps[1], schedule.steps[0]))
        val changed = (PhoneDashboardActions.applyFlowOrder(state, saved, 2_000, true) as PhoneFlowResult.Applied).state
        assertEquals(ActivityKind.STAND, changed.current.kind)
        assertEquals(22_000L, changed.deadlineMs)
        assertEquals(state.periodic, changed.periodic)
        assertEquals(state.shortPostpones, changed.shortPostpones)
        val modified = saved.copy(steps = saved.steps.mapIndexed { i, step -> if (i == 0) step.copy(durationSeconds = 30) else step })
        assertTrue(PhoneDashboardActions.applyFlowOrder(state, modified, 2_000, true) is PhoneFlowResult.Denied)
        assertTrue(PhoneDashboardActions.applyFlowOrder(state.copy(periodic = state.periodic.copy(pending = BreakKind.LONG, pendingUntil = 20_000)), saved, 2_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun reorderAppliesToCurrentRunAndCannotBypassBreaks() {
        val changed = (PhoneDashboardActions.reorderFlow(state, true, 2_000, true) as PhoneFlowResult.Applied).state
        assertNotEquals(state.schedule.steps, changed.schedule.steps)
        assertEquals(state.periodic.progress, changed.periodic.progress)
        assertEquals(state.shortPostpones, changed.shortPostpones)
        assertTrue(PhoneDashboardActions.reorderFlow(state.copy(periodic = state.periodic.copy(pending = BreakKind.LONG, pendingUntil = 20_000)), true, 2_000, true) is PhoneFlowResult.Denied)
        val undo = PhoneDashboardUndo.capture("flow order", state, changed, 2_000, true)!!
        // The original ten-second activity is too close to its deadline to restore safely.
        assertTrue(undo.apply(changed, 3_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun adHocBreakPreservesLimitsAndRespectsGapAndProtection() {
        val ready = state.copy(periodic = state.periodic.copy(progress = state.periodic.progress.copy(workMs = 400_000)))
        val result = (PhoneDashboardActions.startAdHocBreak(ready, 5, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertEquals(BreakKind.SHORT, result.periodic.active)
        assertEquals(302_000L, result.periodic.endAt)
        assertEquals(ready.periodic.longUsage, result.periodic.longUsage)
        assertTrue(PhoneDashboardActions.startAdHocBreak(state, 5, 2_000, zone, true) is PhoneFlowResult.Denied)
        assertTrue(PhoneDashboardActions.startAdHocBreak(ready.copy(holdSince = 1_000, holdOwners = setOf("discipline")), 5, 2_000, zone, true) is PhoneFlowResult.Denied)
    }
    @Test fun resetCountersClearsProgressAndDailyCountsButKeepsCurrentActivity() {
        val result = (PhoneDashboardActions.resetCounters(state, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertEquals(BreakProgressState(0), result.periodic.progress)
        assertEquals(0, result.shortSkips)
        assertEquals(0L, result.completedBreaks!!.countedWorkMs)
        assertEquals(state.deadlineMs, result.deadlineMs)
        assertTrue(PhoneDashboardActions.resetCounters(state.copy(periodic = state.periodic.copy(pending = BreakKind.LONG, pendingUntil = 10_000)), 2_000, zone, true) is PhoneFlowResult.Denied)
    }
    @Test fun undoSkippedPendingShortRestoresItAndItsLimit() {
        val pending = state.copy(pendingShort = PendingShortBreak(1, 500_000), shortSkips = 0)
        val skipped = (ShortBreakActions.skipPending(pending) as PhoneFlowResult.Applied).state
        val undo = PhoneDashboardUndo.capture("break skip", pending, skipped, 2_000, true)!!
        val restored = (undo.apply(skipped, 3_000, true) as PhoneFlowResult.Applied).state
        assertEquals(pending.pendingShort, restored.pendingShort)
        assertEquals(0, restored.shortSkips)
        assertEquals(pending.periodic.progress.lastShortMs, restored.periodic.progress.lastShortMs)
        assertTrue(undo.apply(skipped.copy(periodic = skipped.periodic.copy(active = BreakKind.MEGA, endAt = 100_000)), 3_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun undoStartingPendingNonStrictBreakRestoresPendingAndWorkTime() {
        val pending = state.copy(schedule = schedule.copy(longBreak = policy.copy(strict = false)), periodic = state.periodic.copy(pending = BreakKind.LONG, pendingUntil = 500_000, progress = state.periodic.progress.copy(workMs = 400_000)))
        val started = (PhoneDashboardActions.startPending(pending, 2_000, zone, true) as PhoneFlowResult.Applied).state
        val undo = PhoneDashboardUndo.capture("start postponed break", pending, started, 2_000, true)!!
        val restored = (undo.apply(started, 3_000, true) as PhoneFlowResult.Applied).state
        assertEquals(BreakKind.LONG, restored.periodic.pending)
        assertNull(restored.periodic.active)
        assertEquals(12_000L, restored.deadlineMs)
        assertEquals(pending.periodic.longUsage, restored.periodic.longUsage)
        assertTrue(undo.apply(PhoneTimerHold.acquire(started, "discipline", 2_500), 3_000, true) is PhoneFlowResult.Denied)
        val strict = pending.copy(schedule = schedule)
        val startedStrict = (PhoneDashboardActions.startPending(strict, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertNull(PhoneDashboardUndo.capture("start postponed break", strict, startedStrict, 2_000, false))
    }
    @Test fun undoStartingFlowBreakRestoresPendingAndRejectsStrict() {
        val pending = state.copy(schedule = schedule.copy(shortBreak = policy.copy(strict = false)), pendingShort = PendingShortBreak(1, 500_000), periodic = state.periodic.copy(progress = state.periodic.progress.copy(workMs = 400_000)))
        val started = (PhoneDashboardActions.startPending(pending, 2_000, zone, true) as PhoneFlowResult.Applied).state
        val undo = PhoneDashboardUndo.capture("start postponed break", pending, started, 2_000, true)!!
        val restored = (undo.apply(started, 3_000, true) as PhoneFlowResult.Applied).state
        assertEquals(pending.pendingShort, restored.pendingShort)
        assertEquals(pending.index, restored.index)
        assertNull(restored.shortReturn)
        val strict = pending.copy(schedule = schedule)
        val startedStrict = (PhoneDashboardActions.startPending(strict, 2_000, zone, true) as PhoneFlowResult.Applied).state
        assertNull(PhoneDashboardUndo.capture("start postponed break", strict, startedStrict, 2_000, false))
    }
    @Test fun durationUndoAndResetSupportOnlyNonStrictBreaks() {
        val relaxed = state.copy(schedule = schedule.copy(longBreak = policy.copy(strict = false)), deadlineMs = null, periodic = state.periodic.copy(active = BreakKind.LONG, endAt = 100_000))
        val extended = (PhoneDurationActions.extend(relaxed, 5) as PhoneFlowResult.Applied).state
        val undo = PhoneDurationUndo.capture(relaxed, extended)!!
        assertEquals(undo, PhoneDurationResetStore.decode(PhoneDurationResetStore.encode(undo)))
        assertEquals(100_000L, ((undo.apply(extended, 3_000, true) as PhoneFlowResult.Applied).state.periodic.endAt))
        assertTrue(undo.apply(extended, 80_000, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(PhoneTimerHold.acquire(extended, "discipline", 2_000), 3_000, true) is PhoneFlowResult.Denied)
        val strict = relaxed.copy(schedule = schedule)
        assertNull(PhoneDurationUndo.capture(strict, (PhoneDurationActions.extend(strict, 5) as PhoneFlowResult.Applied).state))
        val flow = state.copy(schedule = schedule.copy(shortBreak = policy.copy(strict = false)), index = 1, deadlineMs = 100_000)
        val flowExtended = (PhoneDurationActions.extend(flow, 5) as PhoneFlowResult.Applied).state
        val flowUndo = PhoneDurationUndo.capture(flow, flowExtended)!!
        assertEquals(100_000L, ((flowUndo.apply(flowExtended, 3_000, true) as PhoneFlowResult.Applied).state.deadlineMs))
        assertTrue(flowUndo.apply(flowExtended.copy(schedule = schedule), 3_000, false) is PhoneFlowResult.Denied)
    }
}
