package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class WorkScheduleResolverTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(hour: Int) = ZonedDateTime.of(2026, 12, 5, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun schedule(id: String, priority: Int, created: Long) = WorkSchedule(id, id, setOf(6), LocalTime.of(9, 0), LocalTime.of(17, 0), priority, created)
    @Test fun higherPriorityThenEarlierCreationWins() {
        val schedules = listOf(schedule("old", 1, 1), schedule("new", 2, 20), schedule("first", 2, 10))
        assertEquals("first", WorkScheduleResolver.resolve(schedules, at(10), zone)!!.id)
        assertNull(WorkScheduleResolver.resolve(schedules, at(17), zone))
    }
    @Test fun disabledOrWrongDayAreIgnored() {
        assertNull(WorkScheduleResolver.resolve(listOf(schedule("x", 1, 1).copy(enabled = false)), at(10), zone))
        assertNull(WorkScheduleResolver.resolve(listOf(schedule("x", 1, 1).copy(days = setOf(1))), at(10), zone))
    }
    @Test fun overnightUsesCurrentActiveDayLikeDesktop() {
        val night = schedule("night", 1, 1).copy(start = LocalTime.of(22, 0), end = LocalTime.of(2, 0))
        assertNotNull(WorkScheduleResolver.resolve(listOf(night), at(23), zone))
        assertNotNull(WorkScheduleResolver.resolve(listOf(night), at(1), zone))
        assertNull(WorkScheduleResolver.resolve(listOf(night), at(2), zone))
    }
}
