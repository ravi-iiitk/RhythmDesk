package app.rhythmdesk.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.LocalDate

/** Versioned local schedule format. Invalid data is rejected rather than silently discarded. */
object ScheduleCodec {
    private fun numbers(values: Set<Int>) = JSONArray(values.sorted())
    private fun numberSet(array: JSONArray) = (0 until array.length()).map { array.getInt(it) }.toSet()
    private fun breakJson(value: BreakDefinition) = JSONObject().put("enabled", value.enabled).put("interval", value.intervalMinutes).put("duration", value.durationMinutes).put("strict", value.strict).put("allowSkip", value.allowSkip).put("maxSkips", value.maxSkips).put("allowPostpone", value.allowPostpone).put("maxPostpones", value.maxPostpones).put("postponeMinutes", numbers(value.postponeMinutes))
    private fun breakValue(json: JSONObject) = BreakDefinition(json.getBoolean("enabled"), json.getInt("interval"), json.getInt("duration"), json.getBoolean("strict"), json.getBoolean("allowSkip"), json.getInt("maxSkips"), json.getBoolean("allowPostpone"), json.getInt("maxPostpones"), numberSet(json.getJSONArray("postponeMinutes")))
    fun encode(values: List<ScheduleDefinition>): String {
        require(values.map { it.id }.toSet().size == values.size)
        val records = JSONArray()
        for (s in values) {
            val steps = JSONArray()
            for (step in s.steps) steps.put(JSONObject().put("id", step.id).put("kind", step.kind.name).put("duration", step.durationSeconds).put("label", step.label).put("overlay", step.showOverlay).put("pause", step.allowPause).put("strict", step.strict).put("work", step.countsAsWork).put("color", step.color).put("message", step.message))
            val focus = JSONArray()
            for (item in s.focusSessions) focus.put(JSONObject().put("id", item.id).put("name", item.name).put("start", item.start.toString()).put("end", item.end.toString()).put("strict", item.strict).put("enabled", item.enabled).put("days", numbers(item.days)).put("dates", JSONArray(item.dates.sorted().map { it.toString() })))
            records.put(JSONObject().put("id", s.id).put("name", s.name).put("enabled", s.enabled).put("days", numbers(s.days)).put("start", s.start.toString()).put("end", s.end.toString()).put("priority", s.priority).put("createdAt", s.createdAt).put("mode", s.mode.name).put("steps", steps).put("sit", s.sitMinutes).put("stand", s.standMinutes).put("up", s.sitToStandSeconds).put("down", s.standToSitSeconds).put("short", breakJson(s.shortBreak)).put("long", breakJson(s.longBreak)).put("mega", breakJson(s.megaBreak)).put("megaName", s.megaName).put("gap", s.minimumBreakGapMinutes).put("transitionsWork", s.transitionsCountAsWork).put("shortWork", s.shortBreaksCountAsWork).put("strictActivities", s.strictActivities).put("noSkip", s.disableActivitySkip).put("transitionPostpone", s.allowTransitionPostpone).put("transitionMax", s.transitionMaxPostpones).put("transitionMinutes", numbers(s.transitionPostponeMinutes)).put("autoStart", s.autoStartNext).put("upStrict", s.sitToStandStrict).put("downStrict", s.standToSitStrict).put("focusSessions", focus))
        }
        return JSONObject().put("version", 1).put("schedules", records).toString()
    }
    fun decode(text: String): List<ScheduleDefinition> {
        val root = JSONObject(text)
        require(root.getInt("version") == 1) { "Unsupported schedule data version" }
        val records = root.getJSONArray("schedules")
        val result = (0 until records.length()).map { index ->
            val s = records.getJSONObject(index); val rawSteps = s.getJSONArray("steps")
            val steps = (0 until rawSteps.length()).map { row -> rawSteps.getJSONObject(row).let { step -> ActivityDefinition(step.getString("id"), ActivityKind.valueOf(step.getString("kind")), step.getInt("duration"), step.getString("label"), step.getBoolean("overlay"), step.getBoolean("pause"), step.getBoolean("strict"), step.getBoolean("work"), step.optString("color", ""), step.optString("message", "")) } }
            val rawFocus = s.optJSONArray("focusSessions") ?: JSONArray()
            val focus = (0 until rawFocus.length()).map { row -> rawFocus.getJSONObject(row).let { f -> DisciplineRule(f.getString("id"), f.getString("name"), LocalTime.parse(f.getString("start")), LocalTime.parse(f.getString("end")), f.getBoolean("strict"), f.getBoolean("enabled"), numberSet(f.getJSONArray("days")), (0 until f.getJSONArray("dates").length()).map { LocalDate.parse(f.getJSONArray("dates").getString(it)) }.toSet()) } }
            ScheduleDefinition(s.getString("id"), s.getString("name"), s.getBoolean("enabled"), numberSet(s.getJSONArray("days")), LocalTime.parse(s.getString("start")), LocalTime.parse(s.getString("end")), s.getInt("priority"), s.getLong("createdAt"), ScheduleMode.valueOf(s.getString("mode")), steps, s.getInt("sit"), s.getInt("stand"), s.getInt("up"), s.getInt("down"), breakValue(s.getJSONObject("short")), breakValue(s.getJSONObject("long")), breakValue(s.getJSONObject("mega")), s.getString("megaName"), s.getInt("gap"), s.getBoolean("transitionsWork"), s.getBoolean("shortWork"), s.getBoolean("strictActivities"), s.getBoolean("noSkip"), s.getBoolean("transitionPostpone"), s.getInt("transitionMax"), numberSet(s.getJSONArray("transitionMinutes")), s.getBoolean("autoStart"), if (s.has("upStrict")) s.getBoolean("upStrict") else null, if (s.has("downStrict")) s.getBoolean("downStrict") else null, focus)
        }
        require(result.map { it.id }.toSet().size == result.size) { "Duplicate schedule ID" }
        return result
    }
}
