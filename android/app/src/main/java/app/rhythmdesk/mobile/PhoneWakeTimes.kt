package app.rhythmdesk.mobile

/** Wake at the next timer boundary; a held or manually paused timer has no active boundary. */
object PhoneWakeTimes {
    fun next(state: PhoneFlowState?, now: Long): Long? {
        if (state == null) return null
        if (state.holdSince != null) return state.manualRest?.endAt?.takeIf { it > now }
        val ruleShort = if (state.schedule.mode == ScheduleMode.RULE_BASED && state.schedule.shortBreak.enabled && !state.paused && state.periodic.active == null && state.periodic.pending == null && state.current.kind in setOf(ActivityKind.SIT, ActivityKind.STAND)) {
            val remaining = state.schedule.shortBreak.intervalMinutes * 60_000L - (state.periodic.progress.workMs - state.periodic.progress.lastShortMs)
            if (remaining > 0) now + remaining else null
        } else null
        val candidates = if (state.periodic.active != null) listOfNotNull(state.periodic.endAt)
            else if (!state.paused) listOfNotNull(state.deadlineMs, state.periodic.pendingUntil, state.pendingShort?.until, ruleShort)
            else emptyList()
        return candidates.filter { it > now }.minOrNull()
    }
}
