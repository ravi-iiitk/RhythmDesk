package app.rhythmdesk.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.LocalDate

/** Translate only schedules whose protection settings the phone can represent. */
object LaptopScheduleMapper {
    fun map(source: JSONObject): ScheduleDefinition {
        val mode = when (source.optString("mode", "rule-based")) {
            "flow-based" -> ScheduleMode.FLOW_BASED
            "rule-based" -> ScheduleMode.RULE_BASED
            else -> throw IllegalArgumentException("Unknown schedule mode.")
        }
        val focus = source.optJSONArray("focusSessions") ?: JSONArray()
        for (i in 0 until focus.length()) {
            val item = focus.getJSONObject(i)
            require(item.optString("mode", "strict") in setOf("strict", "semi-strict")) { "Invalid scheduled Focus mode." }
            require(item.optString("id").isNotBlank() && item.optString("name").isNotBlank()) { "Scheduled Focus needs an ID and name." }
            val start = runCatching { LocalTime.parse(item.getString("startTime")) }.getOrNull()
            val end = runCatching { LocalTime.parse(item.getString("endTime")) }.getOrNull()
            require(start != null && end != null && start != end) { "Invalid scheduled Focus times." }
            item.optJSONArray("daysOfWeek")?.let { days -> require((0 until days.length()).all { days.getInt(it) in 0..6 }) }
            item.optJSONArray("dates")?.let { dates -> require((0 until dates.length()).all { runCatching { LocalDate.parse(dates.getString(it)) }.isSuccess }) }
        }
        val days = source.getJSONArray("activeDays")
        val dayNames = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
        val mappedDays = (0 until days.length()).map { dayNames.indexOf(days.getString(it)).also { day -> require(day >= 0) } }.toSet()
        fun options(array: JSONArray?): Set<Int> = array?.let { (0 until it.length()).map { i -> it.getInt(i) }.toSet() } ?: setOf(2, 5, 10, 15, 20, 30, 45, 60)
        fun breakDefinition(key: String, fallbackEnabled: Boolean = false): BreakDefinition {
            val value = source.optJSONObject(key) ?: return BreakDefinition(fallbackEnabled, 60, 5, false, false, 0, false, 0, emptySet())
            return BreakDefinition(value.optBoolean("enabled", fallbackEnabled), value.optInt("everyMinutes", 60), value.optInt("durationMinutes", 5), value.optBoolean("strictModeEnabled", source.optBoolean("strictModeEnabled")), value.optBoolean("allowSkip", true), value.optInt("maxSkipsPerDay", source.optInt("maxSkipsPerDay", 2)), value.optBoolean("allowPostpone", false), value.optInt("maxPostponesPerDay", source.optInt("maxPostponesPerDay", 0)), options(value.optJSONArray("postponeOptionsMinutes")))
        }
        val transitions = source.optJSONObject("transitions") ?: JSONObject()
        val stepsJson = source.optJSONArray("flowSteps") ?: JSONArray()
        if (mode == ScheduleMode.FLOW_BASED) require(stepsJson.length() > 0)
        val steps = if (mode == ScheduleMode.RULE_BASED) RuleBasedSchedule.workCycle(
            source.getInt("sitMinutes"), source.getInt("standMinutes"),
            transitions.optJSONObject("sitToStand")?.optInt("durationSeconds", 30) ?: 30,
            transitions.optJSONObject("standToSit")?.optInt("durationSeconds", 30) ?: 30,
        ) else (0 until stepsJson.length()).map { index ->
            val value = stepsJson.getJSONObject(index)
            val kind = when (value.getString("type")) { "sit" -> ActivityKind.SIT; "stand" -> ActivityKind.STAND; "sit-to-stand-transition" -> ActivityKind.SIT_TO_STAND; "stand-to-sit-transition" -> ActivityKind.STAND_TO_SIT; "short-break" -> ActivityKind.SHORT_BREAK; "custom" -> ActivityKind.CUSTOM; else -> error("Unsupported flow activity.") }
            val color = value.optString("color", "")
            require(color.isEmpty() || color.matches(Regex("#[0-9a-fA-F]{6}"))) { "Invalid activity color." }
            ActivityDefinition(value.getString("id"), kind, value.getInt("durationSeconds"), value.optString("label", ""), value.optBoolean("showOverlay"), value.optBoolean("allowPause"), value.optBoolean("strictMode"), value.optBoolean("countsAsWork"), color, value.optString("message", ""))
        }
        val strict = source.optBoolean("strictModeEnabled")
        val transition = transitions
        val up = transition.optJSONObject("sitToStand") ?: JSONObject()
        val down = transition.optJSONObject("standToSit") ?: JSONObject()
        val postponeOptions = options(source.optJSONArray("transitionExtensionOptionsMinutes"))
        return ScheduleDefinition("laptop:${source.getString("id")}", source.getString("name"), source.getBoolean("enabled"), mappedDays, LocalTime.parse(source.getString("startTime")), LocalTime.parse(source.getString("endTime")), source.optInt("priority"), source.optLong("createdAt"), mode, steps, source.getInt("sitMinutes"), source.getInt("standMinutes"), up.optInt("durationSeconds", 30).coerceAtLeast(1), down.optInt("durationSeconds", 30).coerceAtLeast(1), breakDefinition("shortBreak"), breakDefinition("longBreak"), breakDefinition("megaBreak"), source.optJSONObject("megaBreak")?.optString("name", "Mega break") ?: "Mega break", source.optInt("minBreakGapMinutes").coerceAtLeast(0), source.optBoolean("transitionsCountAsCumulativeWork", true), source.optBoolean("shortBreaksCountAsCumulativeWork", true), strict, source.optBoolean("noSkipEnabled"), source.optBoolean("allowPostpone", true) && !source.optBoolean("strictTransitions"), source.optInt("maxTransitionExtensionsPerDay", 3).coerceAtLeast(0), postponeOptions, source.optBoolean("autoStartNextActivity", true), up.optBoolean("strictModeEnabled", strict), down.optBoolean("strictModeEnabled", strict))
    }
}
