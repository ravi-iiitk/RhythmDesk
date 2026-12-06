package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneScreenOffPauseTest {
    @Test fun onlyRunsInPhoneOnlyModeOutsideImportantTime() {
        assertTrue(PhoneScreenOffPause.eligible(true, DeviceMode.PHONE_ONLY, false, false))
        assertFalse(PhoneScreenOffPause.eligible(true, DeviceMode.BOTH, false, false))
        assertFalse(PhoneScreenOffPause.eligible(true, DeviceMode.PHONE_ONLY, true, false))
        assertFalse(PhoneScreenOffPause.eligible(true, DeviceMode.PHONE_ONLY, false, true))
        assertFalse(PhoneScreenOffPause.eligible(false, DeviceMode.PHONE_ONLY, false, false))
    }
    @Test fun protectedBreaksRemainActiveAndOtherHoldsArePreserved() {
        val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
        val state = PhoneFlowEngine.start(schedule, 1_000, ZoneId.of("UTC"))
        assertTrue(PhoneScreenOffPause.mayHold(state, true))
        val breakState = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 10_000))
        assertFalse(PhoneScreenOffPause.mayHold(breakState, true))
        val held = PhoneTimerHold.acquire(PhoneTimerHold.acquire(state, "discipline", 2_000), "screen-off-idle", 3_000)
        assertEquals(setOf("discipline"), PhoneTimerHold.release(held, "screen-off-idle", 5_000).holdOwners)
    }
}
