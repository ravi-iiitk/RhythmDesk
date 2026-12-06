package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SharedCalendarFollowTest {
    @Test fun sameEventOnBothDevicesKeepsPhoneRunningThenRefollowsLaptop() {
        val start = 1_000_000L
        val zone = ZoneId.of("UTC")
        val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).copy(id = "laptop:work")
        val original = PhoneFlowEngine.start(schedule, start, zone).copy(origin = RunOrigin.SCHEDULED)
        val laptopPaused = LaptopTimerSnapshot("work", "sit", 0, 500_000, true, start)
        val held = LaptopTimerFollow.apply(original, laptopPaused, start, true, false, true)
        assertTrue("laptop-pause" in held.holdOwners)
        val event = PhoneCalendarEvent("event", "account", "Meeting", start, start + 120_000, false, false, false, false)
        val activeOnPhone = PhoneCalendarAccess.active(listOf(event), start + 1_000, start + 300_000, true, setOf("account"))
        assertTrue(activeOnPhone)
        val independent = LaptopLinkHolds.apply(held, laptopPaused, null, start + 1_000, true, activeOnPhone, true)
        assertNull(independent.holdSince)
        val advanced = PhoneSessionCoordinator.advance(independent, start + 61_000, zone)
        assertTrue(PhoneFlowEngine.remaining(advanced, start + 61_000) < PhoneFlowEngine.remaining(independent, start + 1_000))
        val stillIndependent = LaptopTimerFollow.apply(advanced, laptopPaused.copy(receivedAt = start + 61_000), start + 61_000, true, true, true)
        assertEquals(advanced, stillIndependent)
        val end = start + 120_000
        assertFalse(PhoneCalendarAccess.active(listOf(event), end, end + 1, true, setOf("account")))
        val finished = PhoneSessionCoordinator.advance(stillIndependent, end, zone)
        val synced = LaptopTimerFollow.apply(finished, laptopPaused.copy(paused = false, receivedAt = end), end, true, false, true)
        assertEquals(500_000, PhoneFlowEngine.remaining(synced, end))
    }
}
