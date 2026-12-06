package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class WaterReminderTest {
    @Test fun onlyNotifiesAtTheConfiguredIntervalWhenAvailable() {
        val start = 1_000L
        assertFalse(WaterReminder.due(false, 10, start, start + 600_000, true))
        assertFalse(WaterReminder.due(true, 10, start, start + 599_999, true))
        assertFalse(WaterReminder.due(true, 10, start, start + 600_000, false))
        assertTrue(WaterReminder.due(true, 10, start, start + 600_000, true))
        assertFalse(WaterReminder.due(true, 10, start, start - 1, true))
        assertFalse(WaterReminder.due(true, 4, start, start + 600_000, true))
    }
    @Test fun fullscreenReminderNeverCoversImportantOrProtectedTime() {
        assertTrue(WaterReminder.overlayAllowed(true, false, false, false, false, false))
        assertFalse(WaterReminder.overlayAllowed(false, false, false, false, false, false))
        assertFalse(WaterReminder.overlayAllowed(true, true, false, false, false, false))
        assertFalse(WaterReminder.overlayAllowed(true, false, true, false, false, false))
        assertFalse(WaterReminder.overlayAllowed(true, false, false, true, false, false))
        assertFalse(WaterReminder.overlayAllowed(true, false, false, false, true, false))
        assertFalse(WaterReminder.overlayAllowed(true, false, false, false, false, true))
        assertFalse(WaterReminder.overlayAllowed(true, false, false, false, false, false, true))
    }
}
