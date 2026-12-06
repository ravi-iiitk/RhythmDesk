package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LaptopLinkHoldsTest {
    private val now = 1_000_000L
    private val zone = ZoneId.of("UTC")
    private val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), setOf(1)).copy(id = "laptop:work")
    private val state = PhoneFlowEngine.start(schedule, now, zone).copy(origin = RunOrigin.SCHEDULED)
    private val online = LaptopTimerSnapshot("work", "sit", 0, 300_000, false, now)

    @Test fun offlinePausesAndReconnectReleasesWithoutLosingTime() {
        val held = LaptopLinkHolds.apply(state, null, null, now + 10_000, true, false, true)
        assertTrue(LaptopLinkHolds.OFFLINE in held.holdOwners)
        val remaining = PhoneFlowEngine.remaining(held, now + 100_000)
        val resumed = LaptopLinkHolds.apply(held, online.copy(receivedAt = now + 100_000), null, now + 100_000, true, false, true)
        assertNull(resumed.holdSince)
        assertEquals(remaining, PhoneFlowEngine.remaining(resumed, now + 100_000))
    }
    @Test fun laptopDisciplineRemainsHeldOfflineUntilEnd() {
        val discipline = LaptopDiscipline("Night Rituals", now + 60_000)
        val held = LaptopLinkHolds.apply(state, online, discipline, now, true, false, true)
        assertTrue(LaptopLinkHolds.DISCIPLINE in held.holdOwners)
        assertTrue(LaptopLinkHolds.DISCIPLINE in LaptopLinkHolds.apply(held, null, discipline, now + 30_000, true, false, true).holdOwners)
        val endedOffline = LaptopLinkHolds.apply(held, null, discipline, now + 60_000, true, false, true)
        assertFalse(LaptopLinkHolds.DISCIPLINE in endedOffline.holdOwners)
        assertTrue(LaptopLinkHolds.OFFLINE in endedOffline.holdOwners)
    }
    @Test fun importantTimeKeepsPostureTimerRunningDespiteOfflineOrDiscipline() {
        val held = LaptopLinkHolds.apply(state, null, LaptopDiscipline("Ritual", now + 60_000), now, true, false, true)
        val released = LaptopLinkHolds.apply(held, null, LaptopDiscipline("Ritual", now + 60_000), now + 10_000, true, true, true)
        assertNull(released.holdSince)
        assertTrue(PhoneFlowEngine.remaining(released, now + 20_000) < PhoneFlowEngine.remaining(released, now + 10_000))
    }
    @Test fun disconnectedWaitsForProtectedBreakAndDoesNotAffectPhoneOnly() {
        val active = state.copy(periodic = PeriodicBreakState(active = BreakKind.LONG, endAt = now + 60_000))
        assertNull(LaptopLinkHolds.apply(active, null, null, now, true, false, true).holdSince)
        assertNull(LaptopLinkHolds.apply(state, null, null, now, false, false, true).holdSince)
    }
    @Test fun recoveryFreezesBeforeAdvancingAnUnobservedOfflineInterval() {
        val recovered = LaptopLinkHolds.recover(state, null, null, now + 600_000, true, false, true)
        assertEquals(now, recovered.holdSince)
        val advanced = PhoneSessionCoordinator.advance(recovered, now + 600_000, zone)
        assertEquals(state.index, advanced.index)
        assertEquals(PhoneFlowEngine.remaining(state, now), PhoneFlowEngine.remaining(advanced, now + 600_000))
        assertNull(LaptopLinkHolds.recover(state, null, null, now + 600_000, true, true, true).holdSince)
    }
    @Test fun onlyValidDisciplineDeadlinesAreAccepted() {
        val valid = JSONObject().put("disciplineActive", true).put("disciplineName", "Night Rituals").put("disciplineEndsAt", now + 60_000)
        assertEquals(LaptopDiscipline("Night Rituals", now + 60_000), LaptopDisciplineStore.parse(valid, now))
        assertNull(LaptopDisciplineStore.parse(JSONObject().put("disciplineActive", true), now))
        assertNull(LaptopDisciplineStore.parse(JSONObject(valid.toString()).put("disciplineEndsAt", now - 1), now))
    }
}
