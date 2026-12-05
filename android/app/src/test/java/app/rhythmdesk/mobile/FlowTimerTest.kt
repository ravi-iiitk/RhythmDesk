package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class FlowTimerTest {
    private val steps = listOf(FlowStep("Sit", 1000), FlowStep("Stand", 2000), FlowStep("Break", 3000))
    @Test fun advancesAcrossMissedStepsAndCycles() {
        val start = FlowTimer.start(steps, 100)
        val result = FlowTimer.advance(start, 7300)
        assertEquals("Stand", result.current.label)
        assertEquals(1800, FlowTimer.remaining(result, 7300))
    }
    @Test fun pausePreservesRemainingTime() {
        val paused = FlowTimer.pause(FlowTimer.start(steps, 100), 400)
        assertEquals(700, FlowTimer.remaining(paused, 10000))
        val resumed = FlowTimer.resume(paused, 10000)
        assertEquals(700, FlowTimer.remaining(resumed, 10000))
        assertEquals("Stand", FlowTimer.advance(resumed, 10700).current.label)
    }
    @Test fun restartUsesConfiguredStepDuration() {
        val second = FlowTimer.advance(FlowTimer.start(steps, 0), 1000)
        val restarted = FlowTimer.restart(second, 1500)
        assertEquals(2000, FlowTimer.remaining(restarted, 1500))
    }
    @Test fun pauseAfterDeadlineAppliesToTheCurrentStep() {
        val paused = FlowTimer.pause(FlowTimer.start(steps, 0), 1200)
        assertEquals("Stand", paused.current.label)
        assertEquals(1800, paused.remainingMs)
    }
    @Test fun invalidFlowIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { FlowTimer.start(emptyList(), 0) }
        assertThrows(IllegalArgumentException::class.java) { FlowStep("Sit", 0) }
    }
}
