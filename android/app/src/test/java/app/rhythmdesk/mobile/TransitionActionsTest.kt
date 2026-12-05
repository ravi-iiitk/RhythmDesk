package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TransitionActionsTest {
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).copy(allowTransitionPostpone = true, transitionMaxPostpones = 1, transitionPostponeMinutes = setOf(2, 5), longBreak = defaultSchedule("x", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).longBreak.copy(enabled = false), megaBreak = defaultSchedule("x", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).megaBreak.copy(enabled = false))

    @Test fun postponementContinuesPriorPostureThenReplaysTransition() {
        val transition = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 19 * 60_000L, zone)
        val result = TransitionActions.postpone(transition, 2, 19 * 60_000L) as PhoneFlowResult.Applied
        assertEquals(ActivityKind.SIT, result.state.current.kind)
        assertEquals(1, result.state.transitionPostpones)
        assertEquals(result.state, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(result.state)))
        val replayed = PhoneSessionCoordinator.advance(result.state, 21 * 60_000L, zone)
        assertEquals(ActivityKind.SIT_TO_STAND, replayed.current.kind)
        assertTrue(TransitionActions.postpone(replayed, 2, 21 * 60_000L) is PhoneFlowResult.Denied)
    }
    @Test fun deniesDisabledUnconfiguredPausedAndInvalidSource() {
        val transition = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 19 * 60_000L, zone)
        assertTrue(TransitionActions.postpone(transition, 3, 19 * 60_000L) is PhoneFlowResult.Denied)
        assertTrue(TransitionActions.postpone(transition.copy(schedule = schedule.copy(allowTransitionPostpone = false)), 2, 19 * 60_000L) is PhoneFlowResult.Denied)
        assertTrue(TransitionActions.postpone(PhoneFlowEngine.pause(transition, 19 * 60_000L, zone), 2, 19 * 60_000L) is PhoneFlowResult.Denied)
        val invalid = schedule.copy(steps = schedule.steps.mapIndexed { index, step -> if (index == 0) step.copy(kind = ActivityKind.CUSTOM) else step })
        assertTrue(TransitionActions.postpone(transition.copy(schedule = invalid), 2, 19 * 60_000L) is PhoneFlowResult.Denied)
    }
    @Test fun dailyResetClearsTransitionLimit() {
        val state = PhoneFlowEngine.start(schedule, 0, zone).copy(transitionPostpones = 1)
        assertEquals(0, PhoneFlowEngine.resetDay(state, 24 * 60 * 60_000L, zone).transitionPostpones)
    }
}
