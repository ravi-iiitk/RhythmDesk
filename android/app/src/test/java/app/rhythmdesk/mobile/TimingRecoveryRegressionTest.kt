package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Boundaries that must survive a saved-state round trip and delayed service restart. */
class TimingRecoveryRegressionTest {
    private val zone = ZoneId.of("UTC")
    private val short = BreakDefinition(true, 30, 2, true, true, 1, true, 1, setOf(5))
    private val long = BreakDefinition(true, 90, 7, true, true, 1, true, 1, setOf(5))
    private val mega = BreakDefinition(true, 180, 15, true, true, 1, true, 1, setOf(5))
    private val schedule = ScheduleDefinition("w", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 3600)), 19, 8, 30, 30, short, long, mega, "Mega", 5, true, true, true, true, false, 3, setOf(2), true)

    @Test fun strictBreakAndLimitsSurviveProcessStateRoundTrip() {
        val initial = PeriodicBreakState(BreakProgressState(90 * 60_000L))
        val active = PeriodicBreakController.beginDue(initial, schedule, 10_000, true)
        val delayed = (PeriodicBreakController.postpone(active, schedule, 5, 10_000) as PeriodicBreakResult.Applied).state
        val saved = PhoneFlowEngine.start(schedule, 10_000, zone).copy(periodic = delayed)
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(saved))!!
        assertEquals(delayed, restored.periodic)
        assertNull(PeriodicBreakController.beginDue(restored.periodic, schedule, delayed.pendingUntil!! - 1, true).active)
        val resumed = PeriodicBreakController.beginDue(restored.periodic, schedule, delayed.pendingUntil!!, true)
        assertEquals(BreakKind.LONG, resumed.active)
        assertTrue(PeriodicBreakController.finish(resumed, schedule, resumed.endAt!! - 1) is PeriodicBreakResult.Denied)
        assertTrue(PeriodicBreakController.postpone(resumed, schedule, 5, delayed.pendingUntil!!) is PeriodicBreakResult.Denied)
    }

    @Test fun overlappingOfflineAndDisciplineHoldsSurviveRestartWithoutCountingWork() {
        val start = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 10_000, zone)
        val held = PhoneTimerHold.acquire(PhoneTimerHold.acquire(start, "laptop-offline", 10_000), "laptop-discipline", 20_000)
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(held))!!
        val offlineReleased = PhoneTimerHold.release(restored, "laptop-offline", 120_000)
        assertEquals(setOf("laptop-discipline"), offlineReleased.holdOwners)
        val finalRelease = PhoneTimerHold.release(offlineReleased, "laptop-discipline", 180_000)
        val next = PhoneSessionCoordinator.advance(finalRelease, 181_000, zone)
        assertEquals(11_000L, next.periodic.progress.workMs)
        assertEquals(3_589_000L, PhoneFlowEngine.remaining(next, 181_000))
    }

    @Test fun postponeExpiryStillRespectsMinimumBreakGap() {
        val active = PeriodicBreakController.beginDue(PeriodicBreakState(BreakProgressState(90 * 60_000L)), schedule, 10_000, true)
        val delayed = (PeriodicBreakController.postpone(active, schedule, 5, 10_000) as PeriodicBreakResult.Applied).state
        val nearShort = delayed.copy(progress = delayed.progress.copy(workMs = 92 * 60_000L, lastShortMs = 90 * 60_000L))
        assertNull(PeriodicBreakController.beginDue(nearShort, schedule, delayed.pendingUntil!!, true).active)
        val afterGap = PeriodicBreakController.recordWork(nearShort, 3 * 60_000L)
        assertEquals(BreakKind.LONG, PeriodicBreakController.beginDue(afterGap, schedule, delayed.pendingUntil!!, true).active)
    }

    @Test fun delayedRecoveryFreezesAtDueTimeAndPresentsFullStrictBreak() {
        val fast = schedule.copy(longBreak = long.copy(intervalMinutes = 1), megaBreak = mega.copy(enabled = false))
        val recovered = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(fast, 0, zone), 600_000, zone)
        assertEquals(BreakKind.LONG, recovered.periodic.active)
        assertEquals(60_000L, recovered.periodic.progress.workMs)
        assertEquals(3_540_000L, recovered.remainingMs)
        assertEquals(600_000L + 7 * 60_000L, recovered.periodic.endAt)
        assertTrue(PeriodicBreakController.finish(recovered.periodic, fast, 600_001) is PeriodicBreakResult.Denied)
    }

    @Test fun recoveryDoesNotStartBreakDuringTransitionAndHonorsGap() {
        val flow = schedule.copy(steps = listOf(
            ActivityDefinition("sit", ActivityKind.SIT, 60),
            ActivityDefinition("transition", ActivityKind.SIT_TO_STAND, 30),
            ActivityDefinition("stand", ActivityKind.STAND, 600)
        ), longBreak = long.copy(intervalMinutes = 1), megaBreak = mega.copy(enabled = false), minimumBreakGapMinutes = 2)
        val initial = PhoneFlowEngine.start(flow, 0, zone).copy(periodic = PeriodicBreakState(BreakProgressState(1, lastShortMs = 1)))
        val recovered = PhoneSessionCoordinator.advance(initial, 600_000, zone)
        assertEquals(BreakKind.LONG, recovered.periodic.active)
        assertEquals(ActivityKind.STAND, recovered.current.kind)
        assertEquals(120_001L, recovered.periodic.progress.workMs)
        assertEquals(570_000L, recovered.remainingMs)
    }

    @Test fun recoveryAcrossMidnightDoesNotTreatUnseenBreakAsCompleted() {
        val fast = schedule.copy(longBreak = long.copy(intervalMinutes = 1), megaBreak = mega.copy(enabled = false))
        val beforeMidnight = 86_400_000L - 120_000L
        val recovery = 86_400_000L + 3_600_000L
        val result = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(fast, beforeMidnight, zone), recovery, zone)
        assertEquals(BreakKind.LONG, result.periodic.active)
        assertEquals(60_000L, result.periodic.progress.workMs)
        assertEquals(recovery + 7 * 60_000L, result.periodic.endAt)
    }
}
