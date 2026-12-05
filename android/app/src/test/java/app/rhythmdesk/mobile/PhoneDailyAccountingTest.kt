package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneDailyAccountingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val midnight = Instant.parse("2026-12-05T18:30:00Z").toEpochMilli()
    private val options = BreakDefinition(false, 1000, 2, true, false, 0, false, 0, emptySet())
    private val schedule = ScheduleDefinition("test", "Work", true, (0..6).toSet(), LocalTime.of(9,0), LocalTime.of(17,0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5)), 19, 8, 30, 30, options, options, options, "Mega", 0, false, false, false, false, false, 3, setOf(2), true)
    private fun start(at: Long): PhoneFlowState {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return PhoneFlowEngine.start(schedule, at, zone).copy(completedBreaks = PhoneCompletedBreaks(day, at, activityTrackingStartedAt = at))
    }
    @Test fun splitsWorkAndShortCompletionAtLocalMidnight() {
        val after = PhoneSessionCoordinator.advance(start(midnight - 10_000), midnight + 10_000, zone).completedBreaks!!
        assertEquals(Instant.ofEpochMilli(midnight).atZone(zone).toLocalDate(), after.day)
        assertEquals(5_000L, after.countedWorkMs)
        assertEquals(1L, after.short)
    }
    @Test fun breakEndingExactlyAtMidnightBelongsToNewDay() {
        val after = PhoneSessionCoordinator.advance(start(midnight - 15_000), midnight + 1_000, zone).completedBreaks!!
        assertEquals(1_000L, after.countedWorkMs)
        assertEquals(1L, after.short)
    }
    @Test fun restartAndFastForwardPreserveCounts() {
        val mid = PhoneSessionCoordinator.advance(start(midnight + 1_000), midnight + 8_000, zone)
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(mid))
        val after = PhoneSessionCoordinator.advance(restored, midnight + 61_000, zone).completedBreaks!!
        assertEquals(40_000L, after.countedWorkMs)
        assertEquals(4L, after.short)
    }
    @Test fun aHoldDoesNotCountWorkOrBreaks() {
        val held = PhoneTimerHold.acquire(start(midnight + 1_000), "discipline", midnight + 1_000)
        val later = PhoneSessionCoordinator.advance(held, midnight + 30_000, zone)
        val released = PhoneTimerHold.release(later, "discipline", midnight + 30_000)
        val after = PhoneSessionCoordinator.advance(released, midnight + 35_000, zone).completedBreaks!!
        assertEquals(5_000L, after.countedWorkMs)
        assertEquals(0L, after.short)
    }
    @Test fun skippedShortBreakIsNotRecordedAsCompleted() {
        val allowed = options.copy(enabled = true, allowSkip = true, maxSkips = 5)
        val run = start(midnight + 1_000).let { it.copy(schedule = it.schedule.copy(shortBreak = allowed)) }
        val inBreak = PhoneSessionCoordinator.advance(run, midnight + 12_000, zone)
        val skipped = PhoneFlowEngine.skip(inBreak, midnight + 12_000, zone) as PhoneFlowResult.Applied
        val after = PhoneSessionCoordinator.advance(skipped.state, midnight + 12_000, zone)
        assertEquals(0L, after.completedBreaks!!.short)
    }
}
