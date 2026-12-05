package app.rhythmdesk.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LaptopConfigurationValidatorTest {
    private fun snapshot(schedules: String = "[]", extend: String = "[2,5]", reduce: String = "[1,2]") =
        """{"version":1,"schedules":$schedules,"settings":{"extendOptions":$extend,"preponeOptions":$reduce}}"""
    private val schedule = """{"id":"one","name":"Work","activeDays":["mon"],"startTime":"09:00","endTime":"17:00"}"""
    @Test fun acceptsSnapshot() {
        assertEquals("Work", LaptopConfigurationValidator.validate(snapshot("[$schedule]")).getJSONArray("schedules").getJSONObject(0).getString("name"))
    }
    @Test fun rejectsDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(snapshot("[$schedule,$schedule]")) }
    }
    @Test fun rejectsInvalidDurations() {
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(snapshot(extend = "[0]")) }
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(snapshot(reduce = "[]")) }
    }
    @Test fun rejectsUnknownVersion() {
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(snapshot().replace("\"version\":1", "\"version\":2")) }
    }
}
