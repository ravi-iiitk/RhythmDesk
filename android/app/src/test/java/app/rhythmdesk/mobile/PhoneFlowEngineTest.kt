package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneFlowEngineTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()
    private val policy = BreakDefinition(true, 30, 2, true, true, 1, false, 0, emptySet())
    private fun schedule(auto: Boolean = true) = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5), ActivityDefinition("stand", ActivityKind.STAND, 10)), 19, 8, 30, 30, policy, policy, policy, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), auto)

    @Test fun advancesThroughMultipleCyclesAndRetainsCorrectDeadline() {
        val state = PhoneFlowEngine.advance(PhoneFlowEngine.start(schedule(), now, zone), now + 36_000, zone)
        assertEquals(ActivityKind.SHORT_BREAK, state.current.kind)
        assertEquals(4_000, PhoneFlowEngine.remaining(state, now + 36_000))
    }
    @Test fun manualStartPausesAtNextStepEvenAfterLongGap() {
        val state = PhoneFlowEngine.advance(PhoneFlowEngine.start(schedule(false), now, zone), now + 100_000, zone)
        assertEquals(ActivityKind.SHORT_BREAK, state.current.kind)
        assertTrue(state.paused)
        assertEquals(5_000, state.remainingMs)
    }
    @Test fun breakSkipHasIndependentDailyLimitAndResetsNextDay() {
        val firstBreak = PhoneFlowEngine.advance(PhoneFlowEngine.start(schedule(), now, zone), now + 10_000, zone)
        val skipped = PhoneFlowEngine.skip(firstBreak, now + 10_000, zone) as PhoneFlowResult.Applied
        assertEquals(1, skipped.state.shortSkips)
        assertEquals(ActivityKind.STAND, skipped.state.current.kind)
        val anotherBreak = PhoneFlowEngine.advance(skipped.state, now + 30_000, zone)
        assertTrue(PhoneFlowEngine.skip(anotherBreak, now + 30_000, zone) is PhoneFlowResult.Denied)
        val tomorrow = now + 86_400_000
        val inBreak = anotherBreak.copy(deadlineMs = tomorrow + 5_000)
        val allowed = PhoneFlowEngine.skip(inBreak, tomorrow, zone) as PhoneFlowResult.Applied
        assertEquals(1, allowed.state.shortSkips)
    }
    @Test fun activitySkipCanBeDisabledEvenWhenBreakSkipIsAllowed() {
        assertTrue(PhoneFlowEngine.skip(PhoneFlowEngine.start(schedule(), now, zone), now, zone) is PhoneFlowResult.Denied)
    }
    @Test fun savedStatePreservesSnapshotUsageAndPausedState() {
        val paused = PhoneFlowEngine.advance(PhoneFlowEngine.start(schedule(false), now, zone), now + 10_000, zone).copy(shortSkips = 1, origin = RunOrigin.SCHEDULED)
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(paused))
        assertEquals(paused, restored)
        assertTrue(restored.paused)
        assertEquals(1, restored.shortSkips)
        assertEquals(RunOrigin.SCHEDULED, restored.origin)
        val legacy = org.json.JSONObject(PhoneFlowStateCodec.encode(paused)).apply { remove("origin") }.toString()
        assertEquals(RunOrigin.MANUAL, PhoneFlowStateCodec.decode(legacy).origin)
        assertThrows(IllegalArgumentException::class.java) { PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(paused).replace("\"version\":1", "\"version\":2")) }
    }
    @Test fun pauseResumeAndRestartReconcileTheCurrentStep() {
        val initial = PhoneFlowEngine.start(schedule(), now, zone)
        val paused = PhoneFlowEngine.pause(initial, now + 11_000, zone)
        assertEquals(ActivityKind.SHORT_BREAK, paused.current.kind)
        assertEquals(4_000, paused.remainingMs)
        val resumed = PhoneFlowEngine.resume(paused, now + 50_000, zone)
        assertEquals(4_000, PhoneFlowEngine.remaining(resumed, now + 50_000))
        val restarted = PhoneFlowEngine.restart(resumed, now + 51_000, zone)
        assertEquals(5_000, PhoneFlowEngine.remaining(restarted, now + 51_000))
    }
    @Test fun skippingPausedBreakKeepsNextActivityPaused() {
        val breakState = PhoneFlowEngine.pause(PhoneFlowEngine.start(schedule(), now, zone), now + 10_000, zone)
        val next = (PhoneFlowEngine.skip(breakState, now + 20_000, zone) as PhoneFlowResult.Applied).state
        assertEquals(ActivityKind.STAND, next.current.kind)
        assertTrue(next.paused)
        assertEquals(10_000, next.remainingMs)
    }
}
