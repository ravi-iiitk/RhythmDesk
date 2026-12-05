package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class LaptopImportantTimeTest {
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
