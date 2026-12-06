package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class LaptopImportantTimeTest {
    @Test fun parsesAuthenticatedTimerAndRejectsIncompleteOldStatus() {
        val response = org.json.JSONObject().put("scheduleId", "work").put("phase", "sit").put("remainingMs", 12_000)
            .put("paused", false).put("waitingNext", true).put("flowStepIndex", 0).put("phaseStartedAt", 100)
            .put("flowStepId", "sit").put("flowStepDurationSeconds", 60)
        val snapshot = LaptopImportantTime.parseTimer(response, 500)!!
        assertEquals("work", snapshot.scheduleId)
        assertTrue(snapshot.paused)
        assertEquals("sit", snapshot.flowStepId)
        assertEquals(100, snapshot.phaseStartedAt)
        assertNull(LaptopImportantTime.parseTimer(org.json.JSONObject().put("phase", "sit"), 500))
    }
    @Test fun onlyCurrentPairedAccessIsHonoredAndOlderResponsesCannotRestoreIt() {
        val now = 1_000_000L
        LaptopImportantTime.accept(100, now + 60_000, now)
        assertTrue(LaptopImportantTime.active(now, true))
        assertFalse(LaptopImportantTime.active(now, false))
        assertFalse(LaptopImportantTime.active(now + 60_000, true))
        LaptopImportantTime.accept(200, null, now)
        LaptopImportantTime.accept(150, now + 60_000, now)
        assertFalse(LaptopImportantTime.active(now, true))
        LaptopImportantTime.accept(300, now + 25 * 60 * 60_000L, now)
        assertFalse(LaptopImportantTime.active(now, true))
    }
}
