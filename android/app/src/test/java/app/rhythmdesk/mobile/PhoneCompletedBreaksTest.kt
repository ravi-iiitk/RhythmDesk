package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneCompletedBreaksTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val beforeMidnight = Instant.parse("2026-12-05T18:29:59Z").toEpochMilli()
    private val midnight = beforeMidnight + 1000
    private val policy = BreakDefinition(true, 30, 2, true, true, 3, true, 3, setOf(2))
    private val schedule = ScheduleDefinition("work", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 300)), 19, 8, 30, 30, policy, policy, policy, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), true)
    @Test fun countsByActualLocalCompletionDayAndIgnoresHistoricalEvents() {
        val day = Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate()
        val initial = PhoneCompletedBreaks(day, beforeMidnight)
        assertEquals(initial, initial.record(BreakKind.LONG, beforeMidnight - 1, zone))
        val completed = initial.record(BreakKind.LONG, beforeMidnight, zone).record(BreakKind.MEGA, midnight, zone)
        assertEquals(0 to 1, completed.countsOn(day.plusDays(1)))
        assertEquals(0 to 0, completed.countsOn(day))
        assertEquals(completed, completed.record(BreakKind.LONG, beforeMidnight, zone))
    }
    @Test fun naturalCompletionIsRecordedAndRoundTrips() {
        val initial = PhoneFlowEngine.start(schedule, beforeMidnight, zone)
        val state = initial.copy(periodic = initial.periodic.copy(active = BreakKind.LONG, endAt = midnight), deadlineMs = null, resumeAfterBreak = true, completedBreaks = PhoneCompletedBreaks(Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate(), beforeMidnight))
        val restored = PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(state))
        val after = PhoneSessionCoordinator.advance(restored, midnight, zone)
        assertEquals(1 to 0, after.completedBreaks!!.countsOn(Instant.ofEpochMilli(midnight).atZone(zone).toLocalDate()))
        assertEquals(after, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(after)))
    }
    @Test fun skippedBreakDoesNotCountAsCompletion() {
        val initial = PhoneFlowEngine.start(schedule, beforeMidnight, zone)
        val state = initial.copy(periodic = initial.periodic.copy(active = BreakKind.MEGA, endAt = midnight), deadlineMs = null, completedBreaks = PhoneCompletedBreaks(Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate(), beforeMidnight))
        val skipped = PeriodicBreakController.skip(state.periodic, schedule) as PeriodicBreakResult.Applied
        val after = PhoneSessionCoordinator.advance(state.copy(periodic = skipped.state), beforeMidnight, zone)
        assertEquals(0 to 0, after.completedBreaks!!.countsOn(Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate()))
    }
    @Test fun earlyDismissalDoesNotCountAsNaturalCompletion() {
        val nonStrict = schedule.copy(longBreak = schedule.longBreak.copy(strict = false))
        val initial = PhoneFlowEngine.start(nonStrict, beforeMidnight, zone)
        val state = initial.copy(periodic = initial.periodic.copy(active = BreakKind.LONG, endAt = midnight), deadlineMs = null, completedBreaks = PhoneCompletedBreaks(Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate(), beforeMidnight))
        val ended = PeriodicBreakController.finish(state.periodic, nonStrict, beforeMidnight) as PeriodicBreakResult.Applied
        val after = PhoneSessionCoordinator.advance(state.copy(periodic = ended.state), beforeMidnight, zone)
        assertEquals(0 to 0, after.completedBreaks!!.countsOn(Instant.ofEpochMilli(beforeMidnight).atZone(zone).toLocalDate()))
    }
}
