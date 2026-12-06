package app.rhythmdesk.mobile

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class PhoneCommitmentTimingTest {
    @Test fun acceptsFutureAndOvernightEventsButRejectsPastDatesAndInvalidEnds() {
        val zone = ZoneId.of("Asia/Kolkata")
        val now = ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertTrue(PhoneCommitmentTiming.valid(now + 86_400_000, now + 90_000_000, now, zone))
        assertTrue(PhoneCommitmentTiming.valid(now - 3_600_000, now + 3_600_000, now, zone))
        assertFalse(PhoneCommitmentTiming.valid(now - 86_400_000, now + 3_600_000, now, zone))
        assertFalse(PhoneCommitmentTiming.valid(now + 3_600_000, now + 3_600_000, now, zone))
    }
}
