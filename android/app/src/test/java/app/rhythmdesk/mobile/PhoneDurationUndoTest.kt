package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneDurationUndoTest {
    private val start = 1_000_000L
    private val state = PhoneFlowEngine.start(defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()), start, ZoneId.of("UTC"))
    @Test fun undoesDurationWithoutErasingWorkOrCounters() {
        val changed = (PhoneDurationActions.extend(state, 5) as PhoneFlowResult.Applied).state
        val undo = PhoneDurationUndo.capture(state, changed)!!
        val withProgress = changed.copy(periodic = changed.periodic.copy(progress = changed.periodic.progress.copy(workMs = 45_000)))
        val restored = (undo.apply(withProgress, start + 45_000, true) as PhoneFlowResult.Applied).state
        assertEquals(state.deadlineMs, restored.deadlineMs)
        assertEquals(45_000L, restored.periodic.progress.workMs)
    }
    @Test fun refusesExpiredChangedOrProtectedActivity() {
        val changed = (PhoneDurationActions.extend(state, 5) as PhoneFlowResult.Applied).state
        val undo = PhoneDurationUndo.capture(state, changed)!!
        assertTrue(undo.apply(changed.copy(deadlineMs = changed.deadlineMs!! + 1), start, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(changed, state.deadlineMs!! - 29_000, true) is PhoneFlowResult.Denied)
        assertTrue(undo.apply(PhoneTimerHold.acquire(changed, "discipline", start), start, true) is PhoneFlowResult.Denied)
        val breakState = changed.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = start + 60_000))
        assertTrue(undo.apply(breakState, start, true) is PhoneFlowResult.Denied)
        assertNull(PhoneDurationUndo.capture(breakState, breakState.copy(periodic = breakState.periodic.copy(endAt = start + 120_000))))
    }
}
