package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneDashboardUndoTest {
    private val zone = ZoneId.of("UTC")
    private val state = PhoneFlowEngine.start(defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()), 1_000, zone)
    @Test fun undoRestartPreservesNewWorkAccounting() {
        val changed = PhoneFlowEngine.restart(state, 40_000, zone)
        val undo = PhoneDashboardUndo.capture("restart", state, changed, 40_000, true)!!
        val progressed = changed.copy(periodic = changed.periodic.copy(progress = changed.periodic.progress.copy(workMs = 42_000)))
        val restored = (undo.apply(progressed, 42_000, true) as PhoneFlowResult.Applied).state
        assertEquals(state.deadlineMs, restored.deadlineMs)
        assertEquals(42_000L, restored.periodic.progress.workMs)
    }
    @Test fun refusesExpiredChangedOrHeldStatesAndNeverCapturesBreaks() {
        val changed = PhoneFlowEngine.restart(state, 40_000, zone)
        val undo = PhoneDashboardUndo.capture("restart", state, changed, 40_000, true)!!
        assertTrue(undo.apply(changed, 70_000, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(changed.copy(deadlineMs = changed.deadlineMs!! + 1), 41_000, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(PhoneTimerHold.acquire(changed, "discipline", 40_000), 41_000, true) is PhoneFlowResult.Denied)
        val breakState = changed.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 200_000))
        assertNull(PhoneDashboardUndo.capture("restart", state, breakState, 40_000, true))
    }
    @Test fun durationResetRoundTripsAcrossServiceRestart() {
        val modified = (PhoneDurationActions.extend(state, 5) as PhoneFlowResult.Applied).state
        val original = PhoneDurationUndo.capture(state, modified)!!
        val restored = PhoneDurationResetStore.decode(PhoneDurationResetStore.encode(original))
        assertEquals(original, restored)
        assertTrue(restored.apply(modified, 2_000, true) is PhoneFlowResult.Applied)
        assertTrue(restored.apply(modified.copy(deadlineMs = modified.deadlineMs!! + 1), 2_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun undoCountersPreservesWorkAfterReset() {
        val before = state.copy(periodic = state.periodic.copy(progress = BreakProgressState(300_000, 60_000, 20_000, 10_000)), completedBreaks = PhoneCompletedBreaks(state.usageDay, 1_000, long = 2, short = 3, countedWorkMs = 300_000, activityTrackingStartedAt = 1_000), shortSkips = 2)
        val reset = (PhoneDashboardActions.resetCounters(before, 40_000, zone, true) as PhoneFlowResult.Applied).state
        val undo = PhoneDashboardUndo.capture("counter reset", before, reset, 40_000, true)!!
        val later = reset.copy(periodic = reset.periodic.copy(progress = BreakProgressState(2_000)), completedBreaks = reset.completedBreaks!!.copy(countedWorkMs = 2_000))
        val restored = (undo.apply(later, 42_000, true) as PhoneFlowResult.Applied).state
        assertEquals(302_000, restored.periodic.progress.workMs)
        assertEquals(302_000, restored.completedBreaks!!.countedWorkMs)
        assertEquals(2, restored.completedBreaks!!.long)
        assertEquals(2, restored.shortSkips)
        assertTrue(undo.apply(later.copy(completedBreaks = later.completedBreaks!!.copy(long = 1)), 42_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun undoPostponeRestoresStrictBreakAndRefusesNewProtection() {
        val active = state.copy(deadlineMs = null, remainingMs = 500_000, resumeAfterBreak = true, periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 100_000))
        val postponed = active.copy(deadlineMs = 540_000, periodic = active.periodic.copy(active = null, endAt = null, pending = BreakKind.LONG, pendingUntil = 340_000, longUsage = BreakUsage(postponesToday = 1)), resumeAfterBreak = false)
        val undo = PhoneDashboardUndo.capture("break postponement", active, postponed, 40_000, true)!!
        val restored = (undo.apply(postponed, 42_000, true) as PhoneFlowResult.Applied).state
        assertEquals(BreakKind.LONG, restored.periodic.active)
        assertEquals(102_000L, restored.periodic.endAt)
        assertEquals(0, restored.periodic.longUsage.postponesToday)
        assertNull(restored.deadlineMs)
        assertTrue(undo.apply(PhoneTimerHold.acquire(postponed, "discipline", 41_000), 42_000, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(postponed, 70_000, true) is PhoneFlowResult.Denied)
    }
    @Test fun startNextAndManualPauseAreDistinctAndPersisted() {
        val manual = state.copy(schedule = state.schedule.copy(autoStartNext = false))
        val paused = PhoneFlowEngine.pause(manual, 2_000, zone)
        assertFalse(paused.waitingForNext)
        val waiting = PhoneFlowEngine.advance(manual, manual.deadlineMs!!, zone)
        assertTrue(waiting.waitingForNext)
        assertTrue(PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(waiting)).waitingForNext)
        assertFalse(PhoneFlowEngine.resume(waiting, manual.deadlineMs!!, zone).waitingForNext)
    }
}
