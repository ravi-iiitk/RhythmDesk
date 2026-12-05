package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneImportantTimePolicyTest {
    @Test fun importantTimeReleasesOldPauseAndPostureTimerKeepsRunning() {
        val zone = ZoneId.of("UTC")
        val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
        val started = PhoneFlowEngine.start(schedule, 0, zone)
        val legacyHold = PhoneTimerHold.acquire(started, "important-time", 10_000)
        val released = PhoneImportantTimePolicy.releaseOldAccessHolds(legacyHold, 20_000)
        assertNull(released.holdSince)
        assertEquals(19 * 60_000L - 20_000L, PhoneFlowEngine.remaining(released, 30_000))
        assertFalse(PhoneImportantTimePolicy.holdForDiscipline(true, true))
        assertTrue(PhoneImportantTimePolicy.holdForDiscipline(true, false))
        assertFalse(PhoneImportantTimePolicy.holdForDiscipline(false, false))
    }
    @Test fun releasingOldAccessDoesNotUndoManualPauseOrOtherHold() {
        val zone = ZoneId.of("UTC")
        val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
        val paused = PhoneFlowEngine.pause(PhoneFlowEngine.start(schedule, 0, zone), 5_000, zone)
        val held = PhoneTimerHold.acquire(PhoneTimerHold.acquire(paused, "break-important", 5_000), "other", 7_000)
        val released = PhoneImportantTimePolicy.releaseOldAccessHolds(held, 10_000)
        assertTrue(released.paused)
        assertEquals(setOf("other"), released.holdOwners)
    }
}
