package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneSoundsTest {
    @Test fun respectsMuteDndCallsAndNotificationRestrictions() {
        assertTrue(PhoneSounds.mayPlay(true, 50, true, true, true, true, false))
        assertFalse(PhoneSounds.mayPlay(false, 50, true, true, true, true, false))
        assertFalse(PhoneSounds.mayPlay(true, 0, true, true, true, true, false))
        assertFalse(PhoneSounds.mayPlay(true, 50, false, true, true, true, false))
        assertFalse(PhoneSounds.mayPlay(true, 50, true, false, true, true, false))
        assertFalse(PhoneSounds.mayPlay(true, 50, true, true, false, true, false))
        assertFalse(PhoneSounds.mayPlay(true, 50, true, true, true, false, false))
        assertFalse(PhoneSounds.mayPlay(true, 50, true, true, true, true, true))
    }
}
