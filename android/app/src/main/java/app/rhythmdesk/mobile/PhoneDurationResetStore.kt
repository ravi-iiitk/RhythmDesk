package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject

class PhoneDurationResetStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_duration_reset", Context.MODE_PRIVATE)
    fun load(): PhoneDurationUndo? = prefs.getString("value", null)?.let { runCatching { decode(it) }.getOrNull() }
    fun save(value: PhoneDurationUndo?) { val edit = prefs.edit(); if (value == null) edit.remove("value") else edit.putString("value", encode(value)); check(edit.commit()) }
    companion object {
        fun encode(value: PhoneDurationUndo): String = JSONObject().put("id", value.scheduleId).put("index", value.index).put("before", value.beforeDeadline).put("after", value.afterDeadline).put("beforeRemaining", value.beforeRemaining).put("afterRemaining", value.afterRemaining).put("periodicKind", value.periodicKind?.name ?: JSONObject.NULL).toString()
        fun decode(raw: String): PhoneDurationUndo = JSONObject(raw).let { PhoneDurationUndo(it.getString("id"), it.getInt("index"), it.getLong("before"), it.getLong("after"), it.getLong("beforeRemaining"), it.getLong("afterRemaining"), if (it.isNull("periodicKind")) null else BreakKind.valueOf(it.getString("periodicKind"))) }
    }
}
