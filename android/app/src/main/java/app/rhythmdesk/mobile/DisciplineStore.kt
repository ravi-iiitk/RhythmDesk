package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

object DisciplineCodec {
    fun encode(rules: List<DisciplineRule>): String {
        require(rules.map { it.id }.toSet().size == rules.size)
        val rows = JSONArray()
        rules.forEach { rule -> rows.put(JSONObject().put("id", rule.id).put("name", rule.name).put("start", rule.start.toString()).put("end", rule.end.toString()).put("strict", rule.strict).put("enabled", rule.enabled).put("days", JSONArray(rule.days.sorted())).put("dates", JSONArray(rule.dates.sorted().map { it.toString() }))) }
        return JSONObject().put("version", 1).put("rules", rows).toString()
    }
    fun decode(text: String): List<DisciplineRule> {
        val root = JSONObject(text)
        require(root.getInt("version") == 1) { "Unsupported Discipline data version" }
        val rows = root.getJSONArray("rules")
        val result = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index); val days = row.getJSONArray("days"); val dates = row.getJSONArray("dates")
            DisciplineRule(row.getString("id"), row.getString("name"), LocalTime.parse(row.getString("start")), LocalTime.parse(row.getString("end")), row.getBoolean("strict"), row.getBoolean("enabled"), (0 until days.length()).map { days.getInt(it) }.toSet(), (0 until dates.length()).map { LocalDate.parse(dates.getString(it)) }.toSet())
        }
        require(result.map { it.id }.toSet().size == result.size) { "Duplicate Discipline session ID" }
        return result
    }
}

class DisciplineStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("discipline", Context.MODE_PRIVATE)
    @Synchronized fun load(): List<DisciplineRule> = prefs.getString("data", null)?.let(DisciplineCodec::decode) ?: emptyList()
    @Synchronized fun save(rules: List<DisciplineRule>) { check(prefs.edit().putString("data", DisciplineCodec.encode(rules)).commit()) { "Could not save Discipline sessions." } }
    @Synchronized fun upsert(rule: DisciplineRule) = save(load().filterNot { it.id == rule.id } + rule)
    @Synchronized fun delete(id: String) = save(load().filterNot { it.id == id })
}
