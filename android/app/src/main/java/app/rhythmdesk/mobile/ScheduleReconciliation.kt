package app.rhythmdesk.mobile

import java.time.ZoneId

enum class RunOrigin { MANUAL, SCHEDULED, STANDALONE_REST }
data class CurrentRun(val scheduleId: String, val origin: RunOrigin, val defaultPreview: Boolean = false)
sealed class ScheduleTransition {
    object Keep : ScheduleTransition()
    data class Start(val scheduleId: String) : ScheduleTransition()
    object Stop : ScheduleTransition()
}

/** A sync or schedule boundary must not discard a break, hold, or enforced transition. */
fun reconciliationProtected(state: PhoneFlowState, protectionEnabled: Boolean): Boolean =
    state.holdSince != null || state.manualRest != null || state.periodic.active != null || state.periodic.pending != null ||
        state.pendingShort != null || state.current.kind == ActivityKind.SHORT_BREAK || PhoneProtectionPolicy.protected(state, protectionEnabled)

fun isDefaultPreview(state: PhoneFlowState): Boolean = state.origin == RunOrigin.MANUAL && state.schedule.name == "Preview flow" &&
    state.schedule.steps.map { it.id } == listOf("sit", "stand-up", "stand", "sit-down", "short-break")

/** In Both mode an authenticated active laptop schedule takes precedence when automatic starts are enabled. */
object ScheduleReconciliation {
    fun decide(schedules: List<ScheduleDefinition>, run: CurrentRun?, automatic: Boolean, now: Long, zone: ZoneId, mode: DeviceMode = DeviceMode.PHONE_ONLY, laptop: LaptopTimerSnapshot? = null, important: Boolean = false): ScheduleTransition {
        if (!mode.phoneEnabled) return ScheduleTransition.Keep
        if (run?.origin == RunOrigin.STANDALONE_REST) return ScheduleTransition.Keep
        if (automatic && mode == DeviceMode.BOTH && !important && laptop != null && !laptop.flowStale &&
            now >= laptop.receivedAt && now - laptop.receivedAt <= 25_000 && laptop.remainingMs in 1..86_400_000 &&
            laptop.phase in setOf("sit", "stand", "sit-to-stand-transition", "stand-to-sit-transition", "short-break", "long-break", "mega-break", "custom")) {
            val laptopId = "laptop:${laptop.scheduleId}"
            if (schedules.any { it.id == laptopId && it.steps.isNotEmpty() }) {
                return if (run?.scheduleId == laptopId) ScheduleTransition.Keep else ScheduleTransition.Start(laptopId)
            }
        }
        if (important && run != null) return ScheduleTransition.Keep
        if (run?.origin == RunOrigin.STANDALONE_REST || run?.origin == RunOrigin.MANUAL && !run.defaultPreview) return ScheduleTransition.Keep
        if (!automatic) return if (run == null || run.defaultPreview) ScheduleTransition.Keep else ScheduleTransition.Stop
        val winner = WorkScheduleResolver.resolve(schedules.map { it.schedule() }, now, zone)
        val selected = winner?.takeIf { found -> schedules.any { it.id == found.id && it.steps.isNotEmpty() } }
        return when {
            selected == null && run != null && !run.defaultPreview -> ScheduleTransition.Stop
            selected == null -> ScheduleTransition.Keep
            run?.scheduleId == selected.id -> ScheduleTransition.Keep
            else -> ScheduleTransition.Start(selected.id)
        }
    }
}
