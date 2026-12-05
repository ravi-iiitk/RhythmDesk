package app.rhythmdesk.mobile

import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class ScheduleDefinitionTest {
    private val breakDef = BreakDefinition(true, 90, 7, true, false, 2, true, 3, setOf(2, 5))
    private fun schedule() = ScheduleDefinition("work", "Work", true, setOf(1, 2, 3, 4, 5), LocalTime.of(9, 0), LocalTime.of(17, 0), 1, 1, ScheduleMode.FLOW_BASED, listOf(ActivityDefinition("sit", ActivityKind.SIT, 1140), ActivityDefinition("stand", ActivityKind.STAND, 480)), 19, 8, 30, 30, breakDef, breakDef, breakDef, "Mega", 5, true, true, true, true, false, 3, setOf(2, 5), true)
    @Test fun createsWorkAndBreakRulesWithoutOverwritingIndependentSettings() {
        val schedule = schedule()
        assertEquals("Work", schedule.schedule().name)
        assertEquals(90 * 60_000L, schedule.breakRules().second.intervalMs)
        assertFalse(schedule.longBreak.policy().allowSkip)
        assertTrue(schedule.longBreak.policy().allowPostpone)
    }
    @Test fun rejectsInvalidFlowAndDurations() {
        assertThrows(IllegalArgumentException::class.java) { schedule().copy(steps = emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { schedule().copy(sitMinutes = 0) }
        assertThrows(IllegalArgumentException::class.java) { schedule().copy(steps = listOf(schedule().steps[0], schedule().steps[0])) }
    }
    @Test fun previewUsesSavedFlowOrderLabelsAndDurations() {
        val source = schedule().copy(steps = listOf(ActivityDefinition("s", ActivityKind.STAND, 90, "Desk work"), ActivityDefinition("b", ActivityKind.SHORT_BREAK, 120)))
        val flow = FlowPreview.steps(source)
        assertEquals(listOf("Desk work", "Short break"), flow.map { it.label })
        val timer = FlowTimer.start(flow, 1000)
        assertEquals("Short break", FlowTimer.advance(timer, 91_000).current.label)
        assertEquals(120_000L, flow[1].durationMs)
        assertThrows(IllegalArgumentException::class.java) { FlowPreview.steps(source.copy(mode = ScheduleMode.RULE_BASED)) }
    }
}
