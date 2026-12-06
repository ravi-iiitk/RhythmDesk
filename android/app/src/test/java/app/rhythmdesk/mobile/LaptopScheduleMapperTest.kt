package app.rhythmdesk.mobile
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class LaptopScheduleMapperTest {
    private fun schedule() = JSONObject("""{"id":"abc","name":"Work","enabled":true,"activeDays":["mon","fri"],"startTime":"09:00","endTime":"17:00","mode":"flow-based","sitMinutes":19,"standMinutes":8,"strictModeEnabled":true,"flowSteps":[{"id":"sit","type":"sit","durationSeconds":1140},{"id":"stand","type":"stand","durationSeconds":480}],"focusSessions":[],"shortBreak":{"enabled":true,"everyMinutes":28,"durationMinutes":2,"strictModeEnabled":true,"allowSkip":false,"maxSkipsPerDay":3,"allowPostpone":true,"maxPostponesPerDay":2,"postponeOptionsMinutes":[2,5]},"longBreak":{"enabled":false,"everyMinutes":90,"durationMinutes":7},"transitions":{"sitToStand":{"strictModeEnabled":true,"durationSeconds":30},"standToSit":{"strictModeEnabled":true,"durationSeconds":30}}}""")
    @Test fun mapsIndependentFlowSettings() {
        val result = LaptopScheduleMapper.map(schedule())
        assertEquals("laptop:abc", result.id); assertEquals(setOf(1, 5), result.days); assertTrue(result.shortBreak.strict)
        assertFalse(result.shortBreak.allowSkip); assertEquals(setOf(2, 5), result.shortBreak.postponeMinutes); assertEquals(ActivityKind.STAND, result.steps.last().kind)
    }
    @Test fun rejectsUnsupportedFocusSessions() {
        assertThrows(IllegalArgumentException::class.java) { LaptopScheduleMapper.map(schedule().put("focusSessions", org.json.JSONArray("[{}]"))) }
    }
    @Test fun acceptsValidSemiStrictFocus() {
        val sessions = org.json.JSONArray("""[{"id":"meeting","name":"Focus","startTime":"10:00","endTime":"11:00","mode":"semi-strict","daysOfWeek":[1]}]""")
        assertNotNull(LaptopScheduleMapper.map(schedule().put("focusSessions", sessions)))
    }
    @Test fun ruleBasedWorkCycleIsMappedWithoutAFlowShortStep() {
        val result = LaptopScheduleMapper.map(schedule().put("mode", "rule-based"))
        assertEquals(ScheduleMode.RULE_BASED, result.mode)
        assertEquals(listOf(ActivityKind.SIT, ActivityKind.SIT_TO_STAND, ActivityKind.STAND, ActivityKind.STAND_TO_SIT), result.steps.map { it.kind })
        assertNotNull(ScheduleCatalog.mapLaptop(schedule().put("mode", "rule-based"), true).schedule)
        val now = java.time.Instant.parse("2026-12-07T10:00:00Z").toEpochMilli()
        assertEquals(ScheduleTransition.Start(result.id), ScheduleReconciliation.decide(listOf(result), null, true, now, java.time.ZoneOffset.UTC, DeviceMode.BOTH))
    }
    @Test fun preservesDifferentTransitionProtection() {
        val value = schedule(); value.getJSONObject("transitions").getJSONObject("sitToStand").put("strictModeEnabled", false)
        val saved = ScheduleCodec.decode(ScheduleCodec.encode(listOf(LaptopScheduleMapper.map(value)))).single()
        assertFalse(saved.transitionStrict(ActivityKind.SIT_TO_STAND)); assertTrue(saved.transitionStrict(ActivityKind.STAND_TO_SIT))
    }
    @Test fun preservesProtectedCustomActivitySettings() {
        val value = schedule()
        value.getJSONArray("flowSteps").put(JSONObject("""{"id":"custom","type":"custom","durationSeconds":120,"showOverlay":true,"strictMode":true,"label":"Study","color":"#f59e0b","message":"Stay focused"}"""))
        val mapped = LaptopScheduleMapper.map(value)
        val saved = ScheduleCodec.decode(ScheduleCodec.encode(listOf(mapped))).single()
        val custom = saved.steps.last()
        assertEquals("#f59e0b", custom.color)
        assertEquals("Stay focused", custom.message)
        val atCustom = PhoneFlowEngine.start(saved, 0, java.time.ZoneOffset.UTC).copy(index = saved.steps.lastIndex)
        assertTrue(PhoneProtectionPolicy.strictCustom(atCustom, true))
        assertTrue(PhoneFlowEngine.skip(atCustom, 0, java.time.ZoneOffset.UTC) is PhoneFlowResult.Denied)
    }
    @Test fun mapsDismissibleCustomOverlayAndPauseSetting() {
        val value = schedule()
        value.getJSONArray("flowSteps").put(JSONObject("""{"id":"custom","type":"custom","durationSeconds":120,"showOverlay":true,"allowPause":true,"strictMode":false,"label":"Study"}"""))
        val mapped = ScheduleCodec.decode(ScheduleCodec.encode(listOf(LaptopScheduleMapper.map(value)))).single()
        assertTrue(mapped.steps.last().showOverlay)
        assertTrue(mapped.steps.last().allowPause)
        assertFalse(mapped.steps.last().strict)
    }
    @Test fun laptopSchedulesRemainSeparateAndNeedStrictProtection() {
        val source = schedule()
        val snapshot = JSONObject().put("schedules", org.json.JSONArray().put(source))
        assertTrue(ScheduleCatalog.forTimer(emptyList(), snapshot, false).isEmpty())
        val copied = ScheduleCatalog.forTimer(emptyList(), snapshot, true).single()
        assertEquals("laptop:abc", copied.id)
        assertEquals(source.getString("name"), copied.name)
        assertEquals(ScheduleTransition.Keep, ScheduleReconciliation.decide(listOf(copied), null, true, java.time.Instant.parse("2026-12-07T10:00:00Z").toEpochMilli(), java.time.ZoneOffset.UTC, DeviceMode.LAPTOP_REMOTE))
        assertEquals(ScheduleTransition.Start(copied.id), ScheduleReconciliation.decide(listOf(copied), null, true, java.time.Instant.parse("2026-12-07T10:00:00Z").toEpochMilli(), java.time.ZoneOffset.UTC, DeviceMode.BOTH))
        val phoneRun = PhoneFlowEngine.start(copied, 1000, java.time.ZoneOffset.UTC)
        assertEquals(ActivityKind.SIT, phoneRun.current.kind)
        assertEquals(ActivityKind.STAND, PhoneFlowEngine.advance(phoneRun, 1000 + 1140_000, java.time.ZoneOffset.UTC).current.kind)
        val local = copied.copy(id = "phone-own", name = "Phone schedule")
        assertEquals(listOf("phone-own", "laptop:abc"), ScheduleCatalog.forTimer(listOf(local), snapshot, true).map { it.id })
        assertTrue(ScheduleCatalog.forTimer(listOf(local), null, false).isEmpty())
        assertEquals(listOf("phone-own"), ScheduleCatalog.forTimer(listOf(local), null, true).map { it.id })
    }
}
