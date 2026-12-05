package app.rhythmdesk.mobile

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class DisciplineCodecTest {
    @Test fun recurringAndDatedSessionsRoundTrip() {
        val rules = listOf(DisciplineRule("a", "Night", LocalTime.of(23, 30), LocalTime.of(1, 30), true, days = setOf(1, 2)), DisciplineRule("b", "Interview prep", LocalTime.of(8, 0), LocalTime.of(9, 0), false, dates = setOf(LocalDate.of(2026, 12, 5))))
        assertEquals(rules, DisciplineCodec.decode(DisciplineCodec.encode(rules)))
    }
    @Test fun badVersionAndDuplicatesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { DisciplineCodec.decode("{\"version\":2,\"rules\":[]}") }
        val rule = DisciplineRule("a", "Night", LocalTime.of(23, 0), LocalTime.of(1, 0), true)
        assertThrows(IllegalArgumentException::class.java) { DisciplineCodec.encode(listOf(rule, rule)) }
    }
}
