package app.rhythmdesk.mobile

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

data class LaptopDisciplineSession(val name: String, val start: String, val end: String, val enabled: Boolean, val strict: Boolean, val repeat: String)

object LaptopDisciplineSnapshot {
    // A missing field means an older laptop version, distinct from an empty list.
    fun parse(snapshot: JSONObject): List<LaptopDisciplineSession>? {
        if (!snapshot.has("disciplineSessions")) return null
        val sessions = snapshot.getJSONArray("disciplineSessions")
        require(sessions.length() <= 1000)
        val ids = mutableSetOf<String>()
        val dayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        return (0 until sessions.length()).map { index ->
            val item = sessions.getJSONObject(index)
            val id = item.getString("id")
            val name = item.getString("name")
            require(id.isNotBlank() && id.length <= 512 && ids.add(id) && name.isNotBlank() && name.length <= 120)
            val start = item.getString("startTime")
            val end = item.getString("endTime")
            val timePattern = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
            require(timePattern.matches(start) && timePattern.matches(end) && LocalTime.parse(start) != LocalTime.parse(end))
            val enabled = item.get("enabled") as? Boolean ?: error("Invalid enabled status")
            val mode = item.getString("mode")
            require(mode == "strict" || mode == "non-strict")
            val days = item.getJSONArray("daysOfWeek")
            require(days.length() <= 100)
            val dayValues = (0 until days.length()).map { i ->
                val value = days.get(i)
                require(value is Int && value in 0..6)
                value as Int
            }.distinct().sorted()
            val dates = if (item.has("dates") && !item.isNull("dates")) item.getJSONArray("dates") else null
            require((dates?.length() ?: 0) <= 1000)
            val dateValues = (0 until (dates?.length() ?: 0)).map { i ->
                val date = dates!!.getString(i)
                require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(date) && LocalDate.parse(date).toString() == date)
                date
            }.distinct().sorted()
            val repeat = if (dateValues.isNotEmpty()) dateValues.joinToString() else if (dayValues.isEmpty()) "Every day" else dayValues.joinToString { dayNames[it] }
            LaptopDisciplineSession(name, start, end, enabled, mode == "strict", repeat)
        }
    }
}
