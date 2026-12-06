package app.rhythmdesk.mobile

/** Wake at the next timer boundary; a held or manually paused timer has no active boundary. */
object PhoneWakeTimes {
    fun next(state: PhoneFlowState?, now: Long): Long? {
        if (state == null) return null
        fun dueAt(value: Long): Long = if (value <= now) Math.addExact(now, 1_000) else value
        if (state.holdSince != null) return state.manualRest?.endAt?.let(::dueAt)
        val accountedAt = minOf(state.lastAccountingAt ?: now, now)
        val ruleShort = if (state.schedule.mode == ScheduleMode.RULE_BASED && state.schedule.shortBreak.enabled && !state.paused && state.periodic.active == null && state.periodic.pending == null && state.current.kind in setOf(ActivityKind.SIT, ActivityKind.STAND)) {
            val remaining = state.schedule.shortBreak.intervalMinutes * 60_000L - (state.periodic.progress.workMs - state.periodic.progress.lastShortMs)
            if (remaining > 0) dueAt(Math.addExact(accountedAt, remaining)) else Math.addExact(now, 60_000)
        } else null
        val periodic = if (!state.paused && state.periodic.active == null && state.current.kind in setOf(ActivityKind.SIT, ActivityKind.STAND)) {
            val progress = state.periodic.progress
            listOfNotNull(
                state.schedule.longBreak.takeIf { it.enabled && state.periodic.pending != BreakKind.LONG }?.let { it.intervalMinutes * 60_000L - (progress.workMs - progress.lastLongMs) },
                state.schedule.megaBreak.takeIf { it.enabled && state.periodic.pending != BreakKind.MEGA }?.let { it.intervalMinutes * 60_000L - (progress.workMs - progress.lastMegaMs) },
            ).minOrNull()?.let { if (it > 0) dueAt(Math.addExact(accountedAt, it)) else Math.addExact(now, 60_000) }
        } else null
        // An overdue postponed break can be waiting for the minimum gap; retry at
        // a bounded interval instead of scheduling a tight one-second loop.
        fun pendingAt(value: Long?): Long? = value?.let { if (it <= now) Math.addExact(now, 60_000) else it }
        val candidates = if (state.periodic.active != null) listOfNotNull(state.periodic.endAt?.let(::dueAt))
            else if (!state.paused) listOfNotNull(state.deadlineMs?.let(::dueAt), pendingAt(state.periodic.pendingUntil), pendingAt(state.pendingShort?.until), ruleShort, periodic)
            else emptyList()
        return candidates.minOrNull()
    }
}
