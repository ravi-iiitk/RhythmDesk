package app.rhythmdesk.mobile

data class PhoneManualRest(val endAt: Long, val strict: Boolean, val name: String = "Rest")

/** Manual rest holds the flow without changing break progress or consuming its limits. */
object PhoneManualRestActions {
    fun standalone(minutes: Int, strict: Boolean, now: Long, protectionEnabled: Boolean, zone: java.time.ZoneId, name: String = "Rest"): PhoneFlowResult {
        val base = defaultSchedule("Rest", java.time.LocalTime.of(0, 0), java.time.LocalTime.of(23, 59), (0..6).toSet())
        val schedule = base.copy(id = "standalone-rest", shortBreak = base.shortBreak.copy(enabled = false), longBreak = base.longBreak.copy(enabled = false), megaBreak = base.megaBreak.copy(enabled = false))
        val state = PhoneFlowEngine.start(schedule, now, zone).copy(origin = RunOrigin.STANDALONE_REST)
        return start(state, minutes, strict, now, protectionEnabled, name)
    }
    fun standaloneFinished(state: PhoneFlowState, now: Long): Boolean = state.origin == RunOrigin.STANDALONE_REST && (state.manualRest == null || now >= state.manualRest.endAt)
    fun start(state: PhoneFlowState, minutes: Int, strict: Boolean, now: Long, protectionEnabled: Boolean, name: String = "Rest"): PhoneFlowResult {
        if (minutes !in 1..720) return PhoneFlowResult.Denied(state, "Choose a duration from 1 minute to 12 hours")
        if (strict && !protectionEnabled) return PhoneFlowResult.Denied(state, "Enable strict overlays first")
        if (state.holdSince != null || state.periodic.active != null || state.periodic.pending != null || state.pendingShort != null || state.current.kind == ActivityKind.SHORT_BREAK || PhoneProtectionPolicy.protected(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the current break first")
        val label = name.trim().take(80).ifBlank { "Rest" }
        return PhoneFlowResult.Applied(PhoneTimerHold.acquire(state.copy(manualRest = PhoneManualRest(Math.addExact(now, minutes * 60_000L), strict, label)), "manual-rest", now))
    }
    fun finish(state: PhoneFlowState, now: Long, protectionEnabled: Boolean): PhoneFlowResult {
        val rest = state.manualRest ?: return PhoneFlowResult.Denied(state, "No rest is active")
        if (rest.strict && protectionEnabled && now < rest.endAt) return PhoneFlowResult.Denied(state, "Strict rest cannot be ended early")
        return PhoneFlowResult.Applied(PhoneTimerHold.release(state.copy(manualRest = null), "manual-rest", minOf(now, rest.endAt)))
    }
}
