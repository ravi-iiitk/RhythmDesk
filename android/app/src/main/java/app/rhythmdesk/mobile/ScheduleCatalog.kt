package app.rhythmdesk.mobile

import org.json.JSONObject

/** Phone-owned schedules remain editable; laptop-owned schedules are read-only copies. */
object ScheduleCatalog {
    data class LaptopEntry(val schedule: ScheduleDefinition?, val reason: String?)

    fun needsProtection(schedule: ScheduleDefinition): Boolean = schedule.focusSessions.any { it.enabled } || schedule.strictActivities || schedule.sitToStandStrict == true || schedule.standToSitStrict == true ||
        listOf(schedule.shortBreak, schedule.longBreak, schedule.megaBreak).any { it.enabled && it.strict } ||
        schedule.steps.any { it.strict || it.kind == ActivityKind.CUSTOM && it.showOverlay }

    fun mapLaptop(source: JSONObject, strictProtectionAvailable: Boolean): LaptopEntry {
        val schedule = try { LaptopScheduleMapper.map(source) } catch (error: Exception) {
            return LaptopEntry(null, error.message ?: "This laptop schedule is not supported on the phone yet.")
        }
        val needsProtection = (source.optJSONArray("focusSessions")?.length() ?: 0) > 0 || needsProtection(schedule)
        if (needsProtection && !strictProtectionAvailable) return LaptopEntry(null, "Enable strict phone overlays and permission to run this schedule.")
        return LaptopEntry(schedule, null)
    }

    fun forTimer(local: List<ScheduleDefinition>, snapshot: JSONObject?, strictProtectionAvailable: Boolean): List<ScheduleDefinition> {
        val eligibleLocal = local.filter { strictProtectionAvailable || !needsProtection(it) }
        val schedules = snapshot?.optJSONArray("schedules") ?: return eligibleLocal
        val localIds = local.mapTo(mutableSetOf()) { it.id }
        val laptop = (0 until schedules.length()).mapNotNull { index ->
            runCatching { mapLaptop(schedules.getJSONObject(index), strictProtectionAvailable).schedule }.getOrNull()
        }.filter { it.id !in localIds }
        return eligibleLocal + laptop
    }
}
