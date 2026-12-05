package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ScheduleBoundariesTest {
    private val zone = ZoneId.of("UTC")
    private fun instant(value: String) = Instant.parse(value).toEpochMilli()
    private fun schedule(id: String, days: Set<Int>, start: Int, end: Int, priority: Int = 0) = WorkSchedule(id, id, days, LocalTime.of(start, 0), LocalTime.of(end, 0), priority, 1)
    @Test fun findsStartAndEnd() {
        val work = listOf(schedule("work", setOf(1), 9, 17))
        assertEquals(instant("2026-12-07T09:00:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-12-07T08:00:00Z"), zone))
        assertEquals(instant("2026-12-07T17:00:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-12-07T09:00:00Z"), zone))
    }
    @Test fun overnightUsesCurrentDayMatchingDesktop() {
        val work = listOf(schedule("night", setOf(1), 22, 2))
        assertEquals(instant("2026-12-08T00:00:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-12-07T23:00:00Z"), zone))
    }
    @Test fun ignoresBoundariesThatDoNotChangeTheSelectedSchedule() {
        val work = listOf(schedule("priority", setOf(1), 9, 18, 2), schedule("other", setOf(1), 10, 12, 1))
        assertEquals(instant("2026-12-07T18:00:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-12-07T09:30:00Z"), zone))
    }
    @Test fun disabledOrNoDaysHasNoBoundary() {
        assertNull(ScheduleBoundaries.nextChange(listOf(schedule("empty", emptySet(), 9, 17)), instant("2026-12-07T08:00:00Z"), zone))
    }
    @Test fun daylightSavingRollbackCanEndAWindow() {
        val eastern = ZoneId.of("America/New_York")
        val work = listOf(WorkSchedule("work", "work", setOf(0), LocalTime.of(1, 30), LocalTime.of(2, 30), 0, 0))
        assertEquals(instant("2026-11-01T06:00:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-11-01T05:45:00Z"), eastern))
        assertEquals(instant("2026-11-01T06:30:00Z"), ScheduleBoundaries.nextChange(work, instant("2026-11-01T06:00:00Z"), eastern))
    }
}
