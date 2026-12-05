package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class DeviceModeTest {
    @Test fun eachModeHasTheCorrectDeviceScope() {
        assertTrue(DeviceMode.PHONE_ONLY.phoneEnabled)
        assertFalse(DeviceMode.PHONE_ONLY.laptopEnabled)
        assertFalse(DeviceMode.LAPTOP_REMOTE.phoneEnabled)
        assertTrue(DeviceMode.LAPTOP_REMOTE.laptopEnabled)
        assertTrue(DeviceMode.BOTH.phoneEnabled)
        assertTrue(DeviceMode.BOTH.laptopEnabled)
        assertEquals(3, DeviceMode.entries.size)
    }
}
