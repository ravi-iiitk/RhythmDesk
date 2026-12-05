package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class DisciplineTimingTest {
    @Test fun distinguishesOvernightAndLongSessions() {
        assertEquals(DisciplineTiming(753, true), disciplineTiming("21:30", "10:03"))
        assertEquals(DisciplineTiming(30, true), disciplineTiming("23:45", "00:15"))
        assertEquals(DisciplineTiming(60, false), disciplineTiming("10:00", "11:00"))
        assertNull(disciplineTiming("10:00", "10:00"))
        assertNull(disciplineTiming("bad", "10:00"))
    }
}
