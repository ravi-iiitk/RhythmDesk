package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class LaptopDiscoveryTest {
    @Test fun acceptsOnlyValidPrivateAddressAdvertisements() {
        assertEquals("192.168.1.10" to 48173, LaptopDiscovery.candidate("RHYTHMDESK_REMOTE_V1:48173", "192.168.1.10"))
        assertNull(LaptopDiscovery.candidate("RHYTHMDESK_REMOTE_V1:48173", "8.8.8.8"))
        assertNull(LaptopDiscovery.candidate("other:48173", "10.0.0.1"))
        assertNull(LaptopDiscovery.candidate("RHYTHMDESK_REMOTE_V1:65536", "10.0.0.1"))
        assertNull(LaptopDiscovery.candidate("RHYTHMDESK_REMOTE_V1:48173", "192.168.bad.1"))
    }
}
