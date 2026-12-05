package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneProtectionPolicyTest {
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())

    @Test fun strictBreakIsProtectedOnlyWhenOverlayProtectionIsAvailable() {
        val flow = PhoneFlowEngine.start(schedule, 0, zone)
        val short = flow.copy(index = schedule.steps.indexOfFirst { it.kind == ActivityKind.SHORT_BREAK })
        assertTrue(PhoneProtectionPolicy.strictBreak(short, true))
        assertFalse(PhoneProtectionPolicy.strictBreak(short, false))
        assertFalse(PhoneProtectionPolicy.strictBreak(flow, true))
        val transition = flow.copy(index = schedule.steps.indexOfFirst { it.kind == ActivityKind.SIT_TO_STAND })
        assertTrue(PhoneProtectionPolicy.protected(transition, true))
        assertFalse(PhoneProtectionPolicy.protected(transition, false))
        assertFalse(PhoneProtectionPolicy.protected(transition.copy(schedule = schedule.copy(strictActivities = false)), true))
        val long = flow.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = 60_000))
        assertTrue(PhoneProtectionPolicy.strictBreak(long, true))
        assertFalse(PhoneProtectionPolicy.strictBreak(long.copy(schedule = schedule.copy(longBreak = schedule.longBreak.copy(strict = false))), true))
    }
}
