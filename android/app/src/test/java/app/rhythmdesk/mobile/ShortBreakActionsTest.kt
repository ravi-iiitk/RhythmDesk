package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ShortBreakActionsTest {
    private val zone = ZoneId.of("UTC")
    private val short = BreakDefinition(true, 30, 2, true, true, 1, true, 1, setOf(2, 5))
    private val disabled = BreakDefinition(false, 90, 7, true, false, 0, false, 0, emptySet())
    private val schedule = ScheduleDefinition("w", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 10), ActivityDefinition("break", ActivityKind.SHORT_BREAK, 5), ActivityDefinition("stand", ActivityKind.STAND, 10)), 19, 8, 30, 30, short, disabled, disabled, "Mega", 0, false, false, true, false, false, 3, setOf(2), true)
    @Test fun postponedFlowBreakDoesNotRepeatWhileWaitingAndRestoresInterruptedActivity() {
        val initial = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 10_000, zone)
        val pending = (ShortBreakActions.postpone(initial, 2, 10_000) as PhoneFlowResult.Applied).state
        assertEquals(ActivityKind.STAND, pending.current.kind)
        assertEquals(130_000, pending.pendingShort!!.until)
        assertEquals(pending, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(pending)))
        val waiting = PhoneSessionCoordinator.advance(pending, 129_000, zone)
        assertNotEquals(ActivityKind.SHORT_BREAK, waiting.current.kind)
        val due = PhoneSessionCoordinator.advance(waiting, 130_000, zone)
        assertEquals(ActivityKind.SHORT_BREAK, due.current.kind)
        assertNotNull(due.shortReturn)
        val previous = due.shortReturn!!
        val restored = PhoneSessionCoordinator.advance(due, 135_000, zone)
        assertEquals(previous.index, restored.index)
        assertEquals(previous.remainingMs, PhoneFlowEngine.remaining(restored, 135_000))
        assertNull(restored.shortReturn)
    }
    @Test fun postponementAndSkipRespectTheirOwnLimits() {
        val initial = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 10_000, zone)
        assertTrue(ShortBreakActions.postpone(initial, 10, 10_000) is PhoneFlowResult.Denied)
        val pending = (ShortBreakActions.postpone(initial, 2, 10_000) as PhoneFlowResult.Applied).state
        val skipped = (ShortBreakActions.skipPending(pending) as PhoneFlowResult.Applied).state
        assertEquals(1, skipped.shortSkips)
        assertEquals(1, skipped.shortPostpones)
        assertNull(skipped.pendingShort)
        assertTrue(ShortBreakActions.postpone(initial.copy(shortPostpones = 1), 2, 10_000) is PhoneFlowResult.Denied)
    }
    @Test fun holdShiftsThePostponedDeadline() {
        val initial = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 10_000, zone)
        val pending = (ShortBreakActions.postpone(initial, 2, 10_000) as PhoneFlowResult.Applied).state
        val held = PhoneTimerHold.acquire(pending, "event", 10_000)
        val resumed = PhoneTimerHold.release(held, "event", 40_000)
        assertEquals(160_000, resumed.pendingShort!!.until)
    }
    @Test fun dueMegaBreakReplacesPendingShortBreak() {
        val withMega = schedule.copy(megaBreak = disabled.copy(enabled = true, intervalMinutes = 1))
        val initial = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(withMega, 0, zone), 10_000, zone)
        val pending = (ShortBreakActions.postpone(initial, 2, 10_000) as PhoneFlowResult.Applied).state
        val due = PhoneSessionCoordinator.advance(pending, 60_000, zone)
        assertEquals(BreakKind.MEGA, due.periodic.active)
        assertNull(due.pendingShort)
    }
}
