package app.rhythmdesk.mobile

/** Restore a duration only while the same activity or non-strict break is still active. */
data class PhoneDurationUndo(val scheduleId: String, val index: Int, val beforeDeadline: Long, val afterDeadline: Long, val beforeRemaining: Long, val afterRemaining: Long, val periodicKind: BreakKind? = null) {
    companion object {
        fun capture(before: PhoneFlowState, after: PhoneFlowState): PhoneDurationUndo? {
            if (before.schedule.id != after.schedule.id || before.index != after.index || before.periodic.active != after.periodic.active || before.current.kind !in setOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.CUSTOM, ActivityKind.SHORT_BREAK)) return null
            val kind = before.periodic.active
            if (kind != null && before.schedule.breakFor(kind).strict || kind == null && before.current.kind == ActivityKind.SHORT_BREAK && before.schedule.shortBreak.strict) return null
            val old = if (kind != null) before.periodic.endAt ?: return null else before.deadlineMs ?: return null
            val new = if (kind != null) after.periodic.endAt ?: return null else after.deadlineMs ?: return null
            if (old == new) return null
            return PhoneDurationUndo(before.schedule.id, before.index, old, new, before.remainingMs, after.remainingMs, kind)
        }
    }
    fun apply(state: PhoneFlowState, now: Long, protection: Boolean): PhoneFlowResult {
        val actualDeadline = if (periodicKind != null) state.periodic.endAt else state.deadlineMs
        val strictBreak = periodicKind?.let { state.schedule.breakFor(it).strict } ?: (state.current.kind == ActivityKind.SHORT_BREAK && state.schedule.shortBreak.strict)
        if (state.schedule.id != scheduleId || state.index != index || actualDeadline != afterDeadline || (periodicKind == null && state.paused) || state.holdSince != null || state.periodic.active != periodicKind || state.pendingShort != null || state.periodic.pending != null || strictBreak || PhoneProtectionPolicy.protected(state, protection) || beforeDeadline - now < 30_000L)
            return PhoneFlowResult.Denied(state, "This duration change can no longer be undone")
        return if (periodicKind != null) PhoneFlowResult.Applied(state.copy(periodic = state.periodic.copy(endAt = beforeDeadline))) else PhoneFlowResult.Applied(state.copy(deadlineMs = beforeDeadline, remainingMs = (state.remainingMs + beforeRemaining - afterRemaining).coerceAtLeast(0)))
    }
}
