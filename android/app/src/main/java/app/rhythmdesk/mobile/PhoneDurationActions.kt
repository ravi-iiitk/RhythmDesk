package app.rhythmdesk.mobile

/** Extend a running activity or break without changing any Focus or Discipline deadline. */
object PhoneDurationActions {
    fun reduce(state: PhoneFlowState, minutes: Int, now: Long): PhoneFlowResult {
        if (minutes !in 1..60 || state.holdSince != null || state.paused || state.periodic.active != null || state.current.kind !in setOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.CUSTOM)) return PhoneFlowResult.Denied(state, "Reduction is unavailable")
        val delta = minutes * 60_000L
        val deadline = state.deadlineMs ?: return PhoneFlowResult.Denied(state, "No running timer")
        if (deadline - now < delta + 30_000L) return PhoneFlowResult.Denied(state, "At least 30 seconds must remain")
        return PhoneFlowResult.Applied(state.copy(deadlineMs = deadline - delta, remainingMs = (state.remainingMs - delta).coerceAtLeast(0)))
    }
    fun extend(state: PhoneFlowState, minutes: Int): PhoneFlowResult {
        if (minutes !in 1..60 || state.holdSince != null) return PhoneFlowResult.Denied(state, "Extension is unavailable")
        val delta = minutes * 60_000L
        if (state.periodic.active != null) {
            return PhoneFlowResult.Applied(state.copy(periodic = state.periodic.copy(endAt = Math.addExact(state.periodic.endAt!!, delta))))
        }
        if (state.paused || state.current.kind == ActivityKind.SIT_TO_STAND || state.current.kind == ActivityKind.STAND_TO_SIT) {
            return PhoneFlowResult.Denied(state, "This activity cannot be extended")
        }
        return PhoneFlowResult.Applied(state.copy(deadlineMs = Math.addExact(state.deadlineMs!!, delta), remainingMs = Math.addExact(state.remainingMs, delta)))
    }
}
