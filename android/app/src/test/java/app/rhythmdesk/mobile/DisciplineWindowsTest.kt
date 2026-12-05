package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class DisciplineWindowsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()
    @Test fun overnightUsesDayOnWhichSessionStarts() {
        val rule = DisciplineRule("night", "Night rituals", LocalTime.of(23, 30), LocalTime.of(1, 30), true, days = setOf(3))
        assertNotNull(DisciplineWindows.active(listOf(rule), at(3, 0, 30), zone))
        assertNull(DisciplineWindows.active(listOf(rule), at(3, 1, 30), zone))
    }
    @Test fun strictWinsAndDismissedOccurrenceStaysDismissed() {
        val flex = DisciplineRule("a", "Flexible", LocalTime.of(10, 0), LocalTime.of(12, 0), false)
        val strict = DisciplineRule("b", "Strict", LocalTime.of(10, 0), LocalTime.of(12, 0), true)
        val now = at(5, 11, 0)
        val first = DisciplineWindows.active(listOf(flex, strict), now, zone)!!
        assertEquals("b", first.rule.id)
        assertEquals("a", DisciplineWindows.active(listOf(flex, strict), now, zone, mapOf(first.key to first.end))!!.rule.id)
    }
    @Test fun nextChangeRespectsOvernightAndStrictOverlap() {
        val night = DisciplineRule("night", "Night", LocalTime.of(23, 30), LocalTime.of(1, 30), true, days = setOf(3))
        assertEquals(at(3, 1, 30), DisciplineWindows.nextChange(listOf(night), at(3, 0, 30), zone))
        val normal = DisciplineRule("normal", "Normal", LocalTime.of(10, 0), LocalTime.of(12, 0), false)
        val strict = DisciplineRule("strict", "Strict", LocalTime.of(11, 0), LocalTime.of(11, 30), true)
        assertEquals(at(5, 11, 0), DisciplineWindows.nextChange(listOf(normal, strict), at(5, 10, 30), zone))
        assertEquals(at(5, 11, 30), DisciplineWindows.nextChange(listOf(normal, strict), at(5, 11, 0), zone))
    }
    @Test fun findsSpecificDatesBeyondNextWeek() {
        val specific = DisciplineRule("exam", "Exam", LocalTime.of(10, 0), LocalTime.of(12, 0), true, dates = setOf(LocalDate.of(2026, 12, 25)))
        assertEquals(at(25, 10, 0), DisciplineWindows.nextChange(listOf(specific), at(5, 10, 0), zone))
    }
}
