package app.rhythmdesk.mobile

data class PendingShortBreak(val index: Int, val until: Long)
data class ShortBreakReturn(val index: Int, val remainingMs: Long)

object ShortBreakActions {
    fun postpone(state: PhoneFlowState, minutes: Int, now: Long): PhoneFlowResult {
        if (state.current.kind != ActivityKind.SHORT_BREAK || state.holdSince != null || state.periodic.active != null || state.pendingShort != null) return PhoneFlowResult.Denied(state, "No short break can be postponed")
        val allowed = BreakPolicy.actions(state.schedule.shortBreak.policy(), BreakUsage(state.shortSkips, state.shortPostpones))
        if (minutes !in allowed.postponeMinutes) return PhoneFlowResult.Denied(state, "Postponement is unavailable or its daily limit has been reached")
        val steps = state.schedule.steps
        val restore = state.shortReturn ?: run {
            val index = (1..steps.size).map { (state.index + it) % steps.size }.firstOrNull { steps[it].kind != ActivityKind.SHORT_BREAK }
                ?: return PhoneFlowResult.Denied(state, "There is no activity to resume")
            ShortBreakReturn(index, steps[index].durationSeconds.toLong() * 1000)
        }
        return PhoneFlowResult.Applied(state.copy(index = restore.index, remainingMs = restore.remainingMs, deadlineMs = Math.addExact(now, restore.remainingMs), pendingShort = PendingShortBreak(state.index, Math.addExact(now, minutes * 60_000L)), shortReturn = null, shortPostpones = state.shortPostpones + 1, lastAccountingAt = now))
    }
    fun skipPending(state: PhoneFlowState): PhoneFlowResult {
        if (state.pendingShort == null) return PhoneFlowResult.Denied(state, "No pending short break")
        if (!BreakPolicy.actions(state.schedule.shortBreak.policy(), BreakUsage(state.shortSkips, state.shortPostpones)).canSkip) return PhoneFlowResult.Denied(state, "Short-break skip is unavailable or its daily limit has been reached")
        return PhoneFlowResult.Applied(state.copy(pendingShort = null, shortSkips = state.shortSkips + 1, periodic = state.periodic.copy(progress = state.periodic.progress.completed(BreakKind.SHORT))))
    }
    fun skipActiveInterrupt(state: PhoneFlowState, now: Long): PhoneFlowResult {
        val restore = state.shortReturn ?: return PhoneFlowResult.Denied(state, "No interrupted activity")
        if (!BreakPolicy.actions(state.schedule.shortBreak.policy(), BreakUsage(state.shortSkips, state.shortPostpones)).canSkip) return PhoneFlowResult.Denied(state, "Short-break skip is unavailable or its daily limit has been reached")
        return PhoneFlowResult.Applied(state.copy(index = restore.index, remainingMs = restore.remainingMs, deadlineMs = if (state.paused) null else Math.addExact(now, restore.remainingMs), shortReturn = null, shortSkips = state.shortSkips + 1, periodic = state.periodic.copy(progress = state.periodic.progress.completed(BreakKind.SHORT)), lastAccountingAt = now))
    }
}
