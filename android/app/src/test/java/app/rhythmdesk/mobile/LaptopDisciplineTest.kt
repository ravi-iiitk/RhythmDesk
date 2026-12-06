package app.rhythmdesk.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LaptopDisciplineTest {
    @Test fun distinguishesOlderLaptopFromEmptySessions() {
        assertNull(LaptopDisciplineSnapshot.parse(JSONObject("{}")))
        assertTrue(LaptopDisciplineSnapshot.parse(JSONObject("""{"disciplineSessions":[]}"""))!!.isEmpty())
    }

    @Test fun displaysDatesAndDisabledStatus() {
        val data = JSONObject("""{"disciplineSessions":[{"id":"1","name":"Sleep","startTime":"22:00","endTime":"07:00","daysOfWeek":[1],"dates":["2026-12-06"],"enabled":false,"mode":"strict"}]}""")
        val session = LaptopDisciplineSnapshot.parse(data)!!.single()
        assertEquals("2026-12-06", session.repeat)
        assertFalse(session.enabled)
        assertTrue(session.strict)
    }

    @Test fun rejectsInvalidSessions() {
        val data = JSONObject("""{"disciplineSessions":[{"id":"1","name":"Sleep","startTime":"22:00","endTime":"07:00","daysOfWeek":[8],"enabled":true,"mode":"strict"}]}""")
        assertTrue(runCatching { LaptopDisciplineSnapshot.parse(data) }.isFailure)
    }
}
