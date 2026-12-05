package app.rhythmdesk.mobile

import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class PhoneSessionSummaryTest {
    private val base = PhoneFlowEngine.start(defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()), 0, ZoneId.of("UTC"))
    @Test fun reportsOnlyCountedTimeFromThisRun() {
        assertEquals("0 min", PhoneSessionSummary.countedDuration(base))
        val state = base.copy(periodic = base.periodic.copy(progress = base.periodic.progress.copy(workMs = 3_900_000)))
        assertEquals("1 hr 5 min", PhoneSessionSummary.countedDuration(state))
    }
    @Test fun standaloneRestHasNoFictionalSessionCount() {
        assertNull(PhoneSessionSummary.countedDuration(base.copy(origin = RunOrigin.STANDALONE_REST)))
    }
}
