package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneTimerHoldTest {
    private val zone = ZoneId.of("UTC")
    private val b = BreakDefinition(true, 30, 2, true, false, 0, false, 0, emptySet())
    private val schedule = ScheduleDefinition("w", "Work", true, (0..6).toSet(), LocalTime.of(9, 0), LocalTime.of(17, 0), 0, 0, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 60)), 19, 8, 30, 30, b, b, b, "Mega", 5, true, true, true, true, false, 3, setOf(2), true)
    @Test fun releasePreservesRemainingTimeAndOverlappingOwners() {
        val state = PhoneSessionCoordinator.advance(PhoneFlowEngine.start(schedule, 0, zone), 10_000, zone)
        val held = PhoneTimerHold.acquire(PhoneTimerHold.acquire(state, "event", 10_000), "discipline", 20_000)
        assertEquals(50_000, PhoneFlowEngine.remaining(held, 90_000))
        assertEquals(held, PhoneSessionCoordinator.advance(held, 90_000, zone))
        val one = PhoneTimerHold.release(held, "event", 90_000)
        assertEquals(setOf("discipline"), one.holdOwners)
        val released = PhoneTimerHold.release(one, "discipline", 100_000)
        assertEquals(150_000L, released.deadlineMs)
        assertEquals(50_000, PhoneFlowEngine.remaining(released, 100_000))
        assertEquals(released, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(released)))
    }
    @Test fun manuallyPausedTimerStaysPausedAndBreakDeadlinesShift() {
        val paused = PhoneFlowEngine.pause(PhoneFlowEngine.start(schedule, 0, zone), 5000, zone)
        val held = PhoneTimerHold.acquire(paused, "event", 5000)
        assertTrue(PhoneTimerHold.release(held, "event", 20_000).paused)
        val activeBreak = held.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 30_000))
        val released = PhoneTimerHold.release(activeBreak, "event", 20_000)
        assertEquals(45_000L, released.periodic.endAt)
        assertEquals(held, PhoneFlowStateCodec.decode(PhoneFlowStateCodec.encode(held)))
    }
}
