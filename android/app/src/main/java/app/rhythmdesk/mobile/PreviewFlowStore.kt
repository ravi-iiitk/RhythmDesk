package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Shared by the preview screen and service. This is not the production schedule engine. */
class PreviewFlowStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("rhythmdesk_preview", Context.MODE_PRIVATE)
    fun load(): FlowState? = runCatching {
        val json = JSONObject(prefs.getString("flow", null) ?: return null)
        val array = json.getJSONArray("steps")
        val steps = (0 until array.length()).map { array.getJSONObject(it).let { row -> FlowStep(row.getString("label"), row.getLong("duration")) } }
        FlowState(steps, json.getInt("index"), json.getLong("remaining"), if (json.isNull("deadline")) null else json.getLong("deadline"))
    }.getOrNull()
    fun save(state: FlowState?) {
        if (state == null) { prefs.edit().remove("flow").commit(); return }
        val rows = JSONArray()
        state.steps.forEach { rows.put(JSONObject().put("label", it.label).put("duration", it.durationMs)) }
        check(prefs.edit().putString("flow", JSONObject().put("steps", rows).put("index", state.index).put("remaining", state.remainingMs).put("deadline", state.deadlineMs ?: JSONObject.NULL).toString()).commit())
    }
}
