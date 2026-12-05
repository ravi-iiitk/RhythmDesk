package app.rhythmdesk.mobile

import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class ScheduleCodecTest {
    private val short = BreakDefinition(true, 28, 2, true, false, 2, true, 3, setOf(2, 5))
    private val long = BreakDefinition(true, 90, 7, true, true, 1, false, 2, setOf(2))
    private val mega = BreakDefinition(true, 180, 15, true, false, 0, false, 0, setOf(2))
    private val item = ScheduleDefinition("id", "Work", true, setOf(1, 2), LocalTime.of(9, 0), LocalTime.of(17, 0), 1, 1, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("a", ActivityKind.CUSTOM, 30, "Custom", true, true, true, true)), 19, 8, 30, 30, short, long, mega, "Mega", 5, true, false, true, false, true, 3, setOf(2, 5), true)
    @Test fun preservesAllScheduleSettings() { assertEquals(listOf(item), ScheduleCodec.decode(ScheduleCodec.encode(listOf(item)))) }
    @Test fun rejectsUnknownVersionAndDuplicates() {
        assertThrows(IllegalArgumentException::class.java) { ScheduleCodec.decode("{\"version\":99,\"schedules\":[]}") }
        assertThrows(IllegalArgumentException::class.java) { ScheduleCodec.encode(listOf(item, item)) }
    }
}
