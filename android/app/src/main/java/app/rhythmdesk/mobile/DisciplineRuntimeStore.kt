package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject

class DisciplineRuntimeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("discipline_runtime", Context.MODE_PRIVATE)
    fun enabled(): Boolean = prefs.getBoolean("enabled", false)
    fun setEnabled(value: Boolean) { check(prefs.edit().putBoolean("enabled", value).commit()) }
    fun dismissed(now: Long): Map<String, Long> {
        val json = JSONObject(prefs.getString("dismissed", "{}") ?: "{}")
        return json.keys().asSequence().mapNotNull { key -> json.optLong(key, 0).takeIf { it > now }?.let { key to it } }.toMap()
    }
    fun dismiss(window: DisciplineWindow, now: Long) {
        val result = dismissed(now).toMutableMap()
        result[window.key] = window.end
        val json = JSONObject()
        result.forEach { (key, end) -> json.put(key, end) }
        check(prefs.edit().putString("dismissed", json.toString()).commit())
    }
    fun dismissCurrent(rules: List<DisciplineRule>, now: Long, zone: java.time.ZoneId) {
        val result = dismissed(now).toMutableMap()
        while (true) {
            val active = DisciplineWindows.active(rules, now, zone, result) ?: break
            result[active.key] = active.end
        }
        val json = JSONObject()
        result.forEach { (key, end) -> json.put(key, end) }
        check(prefs.edit().putString("dismissed", json.toString()).commit())
    }
}
