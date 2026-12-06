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
    @Test fun waterSettingsAreOptionalForOlderLaptopsAndValidatedWhenPresent() {
        val valid = snapshot().replace("\"preponeOptions\":[1,2]", "\"preponeOptions\":[1,2],\"waterReminderEnabled\":true,\"waterReminderIntervalMinutes\":25")
        assertEquals(25, LaptopConfigurationValidator.validate(valid).getJSONObject("settings").getInt("waterReminderIntervalMinutes"))
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(valid.replace("25", "61")) }
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(valid.replace(",\"waterReminderEnabled\":true", "")) }
        val withDismiss = valid.replace("\"waterReminderIntervalMinutes\":25", "\"waterReminderIntervalMinutes\":25,\"waterReminderAutoDismissSeconds\":45")
        assertEquals(45, LaptopConfigurationValidator.validate(withDismiss).getJSONObject("settings").getInt("waterReminderAutoDismissSeconds"))
        assertThrows(IllegalArgumentException::class.java) { LaptopConfigurationValidator.validate(withDismiss.replace("Seconds\":45", "Seconds\":121")) }
    }
}
