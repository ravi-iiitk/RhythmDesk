package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject

data class LaptopDiscipline(val name: String, val endsAt: Long)

/** Last confirmed laptop Discipline remains valid through a temporary connection loss. */
class LaptopDisciplineStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("laptop_discipline", Context.MODE_PRIVATE)
    fun load(now: Long): LaptopDiscipline? {
        val end = prefs.getLong("end", 0)
        val name = prefs.getString("name", null)
        return if (name != null && name.isNotBlank() && end > now && end <= now + 24 * 60 * 60_000L) LaptopDiscipline(name, end) else null
    }
    fun save(value: LaptopDiscipline?) {
        val edit = prefs.edit().clear()
        if (value != null) edit.putString("name", value.name).putLong("end", value.endsAt)
        check(edit.commit()) { "Could not save laptop Discipline state." }
    }
    companion object {
        fun parse(response: JSONObject, now: Long): LaptopDiscipline? {
            if (!response.optBoolean("disciplineActive")) return null
            val name = response.optString("disciplineName", "").trim().take(120)
            val end = response.optLong("disciplineEndsAt", 0)
            return if (name.isNotBlank() && end > now && end <= now + 24 * 60 * 60_000L) LaptopDiscipline(name, end) else null
        }
    }
}
