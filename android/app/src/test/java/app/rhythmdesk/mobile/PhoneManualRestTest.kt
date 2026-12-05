package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneManualRestTest {
    private val zone = ZoneId.of("UTC")
    private val policy = BreakDefinition(true, 30, 2, true, true, 1, false, 0, emptySet())
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 300), ActivityDefinition("stand", ActivityKind.STAND, 120)), 19, 8, 30, 30, policy, policy, policy, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), true)
    private val start = 1_000L
    private val state = PhoneFlowEngine.start(schedule, start, zone).copy(periodic = PeriodicBreakState(progress = BreakProgressState(20_000)))
    private fun rest(strict: Boolean = false) = (PhoneManualRestActions.start(state, 2, strict, start, true) as PhoneFlowResult.Applied).state
    @Test fun automaticCompletionResumesActivityAndKeepsBreakProgress() {
        val held = rest()
        assertEquals(121_000L, PhoneWakeTimes.next(held, start))
        assertEquals(held, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(held)))
        val finished = PhoneSessionCoordinator.advance(held, 121_000, zone)
        assertNull(finished.manualRest)
        assertNull(finished.holdSince)
        assertEquals(300_000L, PhoneFlowEngine.remaining(finished, 121_000))
        assertEquals(state.periodic.progress, finished.periodic.progress)
    }
    @Test fun disciplineHoldRemainsAfterRestEnds() {
        val both = PhoneTimerHold.acquire(rest(), "discipline", start + 30_000)
        val afterRest = PhoneSessionCoordinator.advance(both, 121_000, zone)
        assertNull(afterRest.manualRest)
        assertEquals(setOf("discipline"), afterRest.holdOwners)
        val released = PhoneTimerHold.release(afterRest, "discipline", 181_000)
        assertEquals(300_000L, PhoneFlowEngine.remaining(released, 181_000))
    }
    @Test fun strictRestCannotBeEndedEarlyAndRequiresOverlayPermission() {
        val strict = rest(true)
        assertTrue(PhoneProtectionPolicy.protected(strict, true))
        assertTrue(PhoneManualRestActions.finish(strict, start + 1_000, true) is PhoneFlowResult.Denied)
        assertTrue(PhoneManualRestActions.start(state, 2, true, start, false) is PhoneFlowResult.Denied)
        assertTrue(PhoneManualRestActions.finish(strict, 121_000, true) is PhoneFlowResult.Applied)
        assertTrue(PhoneManualRestActions.finish(strict, start + 1_000, false) is PhoneFlowResult.Applied)
    }
    @Test fun activeAndPendingBreaksCannotBeErased() {
        val active = state.copy(periodic = state.periodic.copy(active = BreakKind.LONG, endAt = 5_000))
        val pending = state.copy(periodic = state.periodic.copy(pending = BreakKind.MEGA, pendingUntil = 5_000))
        assertTrue(PhoneManualRestActions.start(active, 2, false, start, true) is PhoneFlowResult.Denied)
        assertTrue(PhoneManualRestActions.start(pending, 2, false, start, true) is PhoneFlowResult.Denied)
    }
    @Test fun standalonePersistsAndCompletesWithoutBecomingAWorkSchedule() {
        val standalone = (PhoneManualRestActions.standalone(2, true, start, true, zone) as PhoneFlowResult.Applied).state
        assertEquals(RunOrigin.STANDALONE_REST, standalone.origin)
        assertEquals(standalone, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(standalone)))
        assertEquals(121_000L, PhoneWakeTimes.next(standalone, start))
        assertFalse(PhoneManualRestActions.standaloneFinished(standalone, start + 60_000))
        assertTrue(PhoneManualRestActions.standaloneFinished(standalone, 121_000))
        assertTrue(ScheduleReconciliation.decide(listOf(schedule), CurrentRun(standalone.schedule.id, standalone.origin), true, start, zone) is ScheduleTransition.Keep)
        val ended = (PhoneManualRestActions.finish(standalone, start + 60_000, false) as PhoneFlowResult.Applied).state
        assertTrue(PhoneManualRestActions.standaloneFinished(ended, start + 60_000))
    }
    @Test fun standaloneStrictRequiresOverlayAndRejectsInvalidDurations() {
        assertTrue(PhoneManualRestActions.standalone(2, true, start, false, zone) is PhoneFlowResult.Denied)
        assertTrue(PhoneManualRestActions.standalone(0, false, start, true, zone) is PhoneFlowResult.Denied)
        assertTrue(PhoneManualRestActions.standalone(721, false, start, true, zone) is PhoneFlowResult.Denied)
    }
}
