package app.rhythmdesk.mobile

import java.time.ZoneId

enum class RunOrigin { MANUAL, SCHEDULED }
data class CurrentRun(val scheduleId: String, val origin: RunOrigin)
sealed class ScheduleTransition {
    object Keep : ScheduleTransition()
    data class Start(val scheduleId: String) : ScheduleTransition()
    object Stop : ScheduleTransition()
}

/** A manual preview is never silently replaced or stopped by a schedule boundary. */
object ScheduleReconciliation {
    fun decide(schedules: List<ScheduleDefinition>, run: CurrentRun?, automatic: Boolean, now: Long, zone: ZoneId, mode: DeviceMode = DeviceMode.PHONE_ONLY): ScheduleTransition {
        if (!mode.phoneEnabled) return ScheduleTransition.Keep
        if (run?.origin == RunOrigin.MANUAL) return ScheduleTransition.Keep
        if (!automatic) return if (run == null) ScheduleTransition.Keep else ScheduleTransition.Stop
        val winner = WorkScheduleResolver.resolve(schedules.map { it.schedule() }, now, zone)
        val selected = winner?.takeIf { found -> schedules.any { it.id == found.id && it.mode == ScheduleMode.FLOW_BASED } }
        return when {
            selected == null && run != null -> ScheduleTransition.Stop
            selected == null -> ScheduleTransition.Keep
            run?.scheduleId == selected.id -> ScheduleTransition.Keep
            else -> ScheduleTransition.Start(selected.id)
        }
    }
}
