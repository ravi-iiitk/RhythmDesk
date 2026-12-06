package app.rhythmdesk.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneLogRetentionTest {
    @Test fun filtersOldEntriesAtTheConfiguredBoundary() {
        val day = 86_400_000L
        val now = 400 * day
        val rows = listOf(PhoneLogEntry(now, "Actions", "now", "Work"), PhoneLogEntry(now - 7 * day, "Breaks", "boundary", "Work"), PhoneLogEntry(now - 7 * day - 1, "Activities", "old", "Work"))
        assertEquals(listOf("now", "boundary"), retainedPhoneEvents(rows, now, 7).map { it.text })
        assertEquals(3, retainedPhoneEvents(rows, now, 30).size)
    }

    @Test fun capsTheNewestEntriesAtOneThousand() {
        val rows = (0..1000).map { PhoneLogEntry(1_000_000L - it, "Actions", "$it", "Work") }
        val kept = retainedPhoneEvents(rows, 1_000_000L, 7)
        assertEquals(1000, kept.size)
        assertEquals("999", kept.last().text)
    }
}
