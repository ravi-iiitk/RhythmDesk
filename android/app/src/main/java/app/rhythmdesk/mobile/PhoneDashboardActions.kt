package app.rhythmdesk.mobile

/** Dashboard resets never erase a due break, an active hold, or counted work. */
object PhoneDashboardActions {
    private fun blocked(state: PhoneFlowState, protectionEnabled: Boolean): Boolean =
        state.holdSince != null || state.periodic.active != null || state.periodic.pending != null ||
            state.pendingShort != null || state.current.kind == ActivityKind.SHORT_BREAK ||
            PhoneProtectionPolicy.protected(state, protectionEnabled)

    fun resetSession(state: PhoneFlowState, now: Long, protectionEnabled: Boolean): PhoneFlowResult {
        if (blocked(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the active or pending break first")
        val remaining = state.schedule.steps.first().durationSeconds * 1_000L
        return PhoneFlowResult.Applied(state.copy(
            index = 0,
            remainingMs = remaining,
            deadlineMs = if (state.paused) null else Math.addExact(now, remaining),
            lastAccountingAt = now,
            shortReturn = null,
        ))
    }

    fun resetLimits(state: PhoneFlowState, protectionEnabled: Boolean): PhoneFlowResult {
        if (blocked(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the active or pending break first")
        return PhoneFlowResult.Applied(state.copy(
            shortSkips = 0,
            shortPostpones = 0,
            transitionPostpones = 0,
            periodic = state.periodic.copy(longUsage = BreakUsage(), megaUsage = BreakUsage(), shortUsage = BreakUsage()),
        ))
    }
}
