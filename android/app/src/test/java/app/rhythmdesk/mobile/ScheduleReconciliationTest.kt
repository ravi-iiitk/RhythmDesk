package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ScheduleReconciliationTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-07T10:00:00Z").toEpochMilli()
    private val options = BreakDefinition(true, 30, 2, true, false, 0, false, 0, emptySet())
    private fun schedule(id: String, priority: Int = 0) = ScheduleDefinition(id, id, true, setOf(1), LocalTime.of(9, 0), LocalTime.of(17, 0), priority, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 60)), 19, 8, 30, 30, options, options, options, "Mega", 5, true, true, true, true, false, 3, setOf(2), true)
    @Test fun startsHighestPriorityAndDoesNotRestartSameRun() {
        val schedules = listOf(schedule("low"), schedule("high", 2))
        assertEquals(ScheduleTransition.Start("high"), ScheduleReconciliation.decide(schedules, null, true, now, zone))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, CurrentRun("high", RunOrigin.SCHEDULED), true, now, zone))
        assertEquals(ScheduleTransition.Start("high"), ScheduleReconciliation.decide(schedules, CurrentRun("low", RunOrigin.SCHEDULED), true, now, zone))
    }
    @Test fun endsScheduledRunWhenWindowEndsOrAutomaticDisabled() {
        val work = schedule("work")
        assertEquals(ScheduleTransition.Stop, ScheduleReconciliation.decide(listOf(work), CurrentRun("work", RunOrigin.SCHEDULED), true, now + 8 * 60 * 60_000, zone))
        assertEquals(ScheduleTransition.Stop, ScheduleReconciliation.decide(listOf(work), CurrentRun("work", RunOrigin.SCHEDULED), false, now, zone))
    }
    @Test fun neverOverwritesOrStopsManualRun() {
        val run = CurrentRun("manual", RunOrigin.MANUAL)
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(listOf(schedule("work")), run, true, now, zone))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(emptyList(), run, false, now, zone))
    }
    @Test fun defaultPreviewYieldsToAnActiveScheduledRunButIsNotStoppedWithoutOne() {
        val preview = CurrentRun("preview", RunOrigin.MANUAL, defaultPreview = true)
        assertEquals(ScheduleTransition.Start("laptop:work"), ScheduleReconciliation.decide(listOf(schedule("laptop:work")), preview, true, now, zone, DeviceMode.BOTH))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(emptyList(), preview, true, now, zone, DeviceMode.BOTH))
    }
    @Test fun ruleBasedSchedulesCanStartAutomatically() {
        assertEquals(ScheduleTransition.Start("work"), ScheduleReconciliation.decide(listOf(schedule("work").copy(mode = ScheduleMode.RULE_BASED)), null, true, now, zone))
        val higher = schedule("rule", 10).copy(mode = ScheduleMode.RULE_BASED)
        assertEquals(ScheduleTransition.Start("rule"), ScheduleReconciliation.decide(listOf(schedule("flow"), higher), null, true, now, zone))
    }
    @Test fun remoteOnlyDoesNotStartOrStopPhoneRuns() {
        val schedules = listOf(schedule("work"))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, null, true, now, zone, DeviceMode.LAPTOP_REMOTE))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, CurrentRun("work", RunOrigin.SCHEDULED), false, now, zone, DeviceMode.LAPTOP_REMOTE))
        assertEquals(ScheduleTransition.Start("work"), ScheduleReconciliation.decide(schedules, null, true, now, zone, DeviceMode.BOTH))
    }
    @Test fun syncCannotReplaceAnActiveOrPendingBreak() {
        val started = PhoneFlowEngine.start(schedule("work"), now, zone)
        assertFalse(reconciliationProtected(started, true))
        val active = started.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = now + 60_000))
        assertTrue(reconciliationProtected(active, true))
        val pending = started.copy(periodic = PeriodicBreakState(pending = BreakKind.MEGA, pendingUntil = now + 60_000))
        assertTrue(reconciliationProtected(pending, true))
    }
    @Test fun activeLaptopOverridesDifferentManualScheduleOnlyInBothMode() {
        val schedules = listOf(schedule("laptop:weekend"), schedule("laptop:resy"))
        val run = CurrentRun("laptop:resy", RunOrigin.MANUAL)
        val laptop = LaptopTimerSnapshot("weekend", "sit", 0, 50_000, false, now)
        assertEquals(ScheduleTransition.Start("laptop:weekend"), ScheduleReconciliation.decide(schedules, run, true, now, zone, DeviceMode.BOTH, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, run, true, now, zone, DeviceMode.PHONE_ONLY, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, run, false, now, zone, DeviceMode.BOTH, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, run, true, now, zone, DeviceMode.BOTH, laptop, important = true))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, run, true, now + 26_000, zone, DeviceMode.BOTH, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, run, true, now, zone, DeviceMode.BOTH, laptop.copy(flowStale = true)))
    }
    @Test fun activeLaptopCanStartAnOutOfHoursScheduleAndCannotOverrideRest() {
        val schedules = listOf(schedule("laptop:weekend").copy(start = LocalTime.of(12, 0)))
        val laptop = LaptopTimerSnapshot("weekend", "stand", 0, 50_000, false, now)
        assertEquals(ScheduleTransition.Start("laptop:weekend"), ScheduleReconciliation.decide(schedules, null, true, now, zone, DeviceMode.BOTH, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(schedules, CurrentRun("rest", RunOrigin.STANDALONE_REST), true, now, zone, DeviceMode.BOTH, laptop))
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(emptyList(), CurrentRun("manual", RunOrigin.MANUAL), true, now, zone, DeviceMode.BOTH, laptop))
    }
}
