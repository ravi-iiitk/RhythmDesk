package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneEventNotificationsTest {
    @Test fun mapsOnlySupportedActionEventsToDistinctChannels() {
        assertEquals(PhoneEventNotifications.postpone, PhoneEventNotifications.forAction(PreviewTimerService.POSTPONE))
        assertEquals(PhoneEventNotifications.reset, PhoneEventNotifications.forAction(PreviewTimerService.RESET_SESSION))
        assertEquals(PhoneEventNotifications.restStart, PhoneEventNotifications.forAction(PreviewTimerService.START_STRICT_REST))
        assertEquals(PhoneEventNotifications.restEnd, PhoneEventNotifications.forAction(PreviewTimerService.FINISH_REST))
        assertNull(PhoneEventNotifications.forAction(PreviewTimerService.PAUSE))
        assertEquals(PhoneEventNotifications.configurable.size, PhoneEventNotifications.configurable.map { it.id }.toSet().size)
    }
}
