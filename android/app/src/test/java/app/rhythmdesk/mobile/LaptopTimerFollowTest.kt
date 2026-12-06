package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class LaptopTimerFollowTest {
    private val now = 1_000_000L
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), setOf(1)).copy(id = "laptop:work")
    private val state = PhoneFlowEngine.start(schedule, now, zone).copy(origin = RunOrigin.SCHEDULED)
    private fun snapshot(paused: Boolean = false) = LaptopTimerSnapshot("work", "sit", 0, 30_000, paused, now)

    @Test fun alignsSameWorkStepAndKeepsIndependentDuringImportantTime() {
        val aligned = LaptopTimerFollow.apply(state, snapshot(), now, true, false, true)
        assertEquals(30_000, PhoneFlowEngine.remaining(aligned, now))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot(), now, true, true, true))
    }
    @Test fun laptopPauseIsReleasedForImportantTimeAndOffline() {
        val held = LaptopTimerFollow.apply(state, snapshot(true), now, true, false, true)
        assertTrue("laptop-pause" in held.holdOwners)
        assertNull(LaptopTimerFollow.apply(held, snapshot(true), now + 1_000, true, true, true).holdSince)
        assertNull(LaptopTimerFollow.apply(held, snapshot(true), now + 30_000, true, false, true).holdSince)
    }
    @Test fun neverInterruptsBreakAndRejectsInvalidFlowIndex() {
        val inBreak = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = now + 60_000))
        assertEquals(inBreak, LaptopTimerFollow.apply(inBreak, snapshot(), now, true, false, true))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(phase = "stand"), now, true, false, true))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(flowStepIndex = 1), now, true, false, true))
    }
    @Test fun reconnectDeliversTransitionBeforeDifferentPosture() {
        val stand = snapshot().copy(phase = "stand", flowStepIndex = 2)
        val transition = LaptopTimerFollow.apply(state, stand, now, true, false, true)
        assertEquals(ActivityKind.SIT_TO_STAND, transition.current.kind)
        assertEquals(30_000, PhoneFlowEngine.remaining(transition, now))
        val later = now + 30_000
        val advanced = PhoneSessionCoordinator.advance(transition, later, zone)
        val followed = LaptopTimerFollow.apply(advanced, stand.copy(receivedAt = later, remainingMs = 200_000), later, true, false, true)
        assertEquals(ActivityKind.STAND, followed.current.kind)
        assertEquals(200_000, PhoneFlowEngine.remaining(followed, later))
    }
    @Test fun laptopBreakIsServedOnceAndSurvivesRestart() {
        val remote = snapshot().copy(phase = "long-break", phaseStartedAt = 1234, remainingMs = 50_000)
        val breakStarted = LaptopTimerFollow.apply(state, remote, now, true, false, true)
        assertEquals(BreakKind.LONG, breakStarted.periodic.active)
        assertEquals(now + 7 * 60_000, breakStarted.periodic.endAt)
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(breakStarted))
        assertEquals(breakStarted, restored)
        val finish = now + 7 * 60_000
        val completed = PhoneSessionCoordinator.advance(restored, finish, zone)
        val repeated = LaptopTimerFollow.apply(completed, remote.copy(receivedAt = finish), finish, true, false, true)
        assertNull(repeated.periodic.active)
        assertEquals(completed.followedLaptopBreak, repeated.followedLaptopBreak)
    }
    @Test fun transitionAndBreakRemainIndependentDuringImportantTime() {
        val remote = snapshot().copy(phase = "long-break", phaseStartedAt = 1234)
        assertEquals(state, LaptopTimerFollow.apply(state, remote, now, true, true, true))
        val transition = state.copy(index = 1, remainingMs = 30_000, deadlineMs = now + 30_000)
        assertEquals(transition, LaptopTimerFollow.apply(transition, remote, now, true, false, true))
    }
    @Test fun phoneAdvancesWhileLaptopIsPausedForImportantTime() {
        val held = LaptopTimerFollow.apply(state, snapshot(true), now, true, false, true)
        val independent = LaptopTimerFollow.apply(held, snapshot(true), now + 1_000, true, true, true)
        val afterSit = independent.deadlineMs!!
        val next = PhoneSessionCoordinator.advance(independent, afterSit, zone)
        assertEquals(ActivityKind.SIT_TO_STAND, next.current.kind)
        assertEquals(next, LaptopTimerFollow.apply(next, snapshot(true).copy(receivedAt = afterSit), afterSit, true, true, true))
    }
    @Test fun followsMinimumGapBeforeStartingLaptopBreak() {
        val recent = state.copy(periodic = state.periodic.copy(progress = BreakProgressState(workMs = 200_000, lastShortMs = 190_000)))
        val remote = snapshot().copy(phase = "long-break", phaseStartedAt = 1234)
        assertEquals(recent, LaptopTimerFollow.apply(recent, remote, now, true, false, true))
    }
    @Test fun aNewLaptopBreakOccurrenceCanStartAfterEarlierOne() {
        val previous = state.copy(followedLaptopBreak = "work:long-break:100")
        val remote = snapshot().copy(phase = "long-break", phaseStartedAt = 200)
        assertEquals(BreakKind.LONG, LaptopTimerFollow.apply(previous, remote, now, true, false, true).periodic.active)
    }
    @Test fun staleFlowOrOtherScheduleDoesNotAlterPhone() {
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(flowStale = true), now, true, false, true))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(scheduleId = "other"), now, true, false, true))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(flowStepId = "different"), now, true, false, true))
        assertEquals(state, LaptopTimerFollow.apply(state, snapshot().copy(flowStepDurationSeconds = 1), now, true, false, true))
    }
    @Test fun doesNotResumeManualPause() {
        val paused = PhoneFlowEngine.pause(state, now, zone)
        assertTrue(LaptopTimerFollow.apply(paused, snapshot(), now, true, false, true).paused)
    }
    @Test fun localTransitionPostponementIsNotOverwrittenByLaptopAndSurvivesRestart() {
        val configured = schedule.copy(allowTransitionPostpone = true, transitionMaxPostpones = 3, transitionPostponeMinutes = setOf(2))
        val transition = state.copy(schedule = configured, index = 1, remainingMs = 20_000, deadlineMs = now + 20_000)
        val postponed = (TransitionActions.postpone(transition, 2, now) as PhoneFlowResult.Applied).state
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(postponed))
        val remote = snapshot().copy(phase = "sit-to-stand-transition", flowStepIndex = 1, remainingMs = 20_000)
        val followed = LaptopTimerFollow.apply(restored, remote, now + 1_000, true, false, true)
        assertEquals(ActivityKind.SIT, followed.current.kind)
        assertEquals(119_000, PhoneFlowEngine.remaining(followed, now + 1_000))
        val due = now + 120_000
        val advanced = PhoneSessionCoordinator.advance(followed, due, zone)
        val after = LaptopTimerFollow.apply(advanced, remote.copy(receivedAt = due), due, true, false, true)
        assertEquals(ActivityKind.SIT_TO_STAND, after.current.kind)
        assertNull(after.postponedPostureIndex)
    }
}
