package app.rhythmdesk.mobile

import android.content.Context

class ScheduleStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("schedules", Context.MODE_PRIVATE)
    @Synchronized fun load(): List<ScheduleDefinition> = prefs.getString("data", null)?.let(ScheduleCodec::decode) ?: emptyList()
    @Synchronized fun save(schedules: List<ScheduleDefinition>) {
        val encoded = ScheduleCodec.encode(schedules)
        check(prefs.edit().putString("data", encoded).commit()) { "Could not save schedules." }
    }
    @Synchronized fun upsert(schedule: ScheduleDefinition) {
        val existing = load()
        save(existing.filterNot { it.id == schedule.id } + schedule)
    }
    @Synchronized fun delete(id: String) { save(load().filterNot { it.id == id }) }
}
