package app.rhythmdesk.mobile

/** A flow estimate, not a promise: periodic breaks, postponements and manual changes can alter it. */
object PhoneBreakPreview {
    fun nextShortMs(state: PhoneFlowState, now: Long): Long? {
        if (state.pendingShort != null || state.periodic.active != null || state.periodic.pending != null || state.current.kind == ActivityKind.SHORT_BREAK || state.holdSince != null || state.paused || !state.schedule.autoStartNext) return null
        if (state.schedule.mode == ScheduleMode.RULE_BASED) {
            if (!state.schedule.shortBreak.enabled) return null
            val progress = state.periodic.progress
            return (state.schedule.shortBreak.intervalMinutes * 60_000L - (progress.workMs - progress.lastShortMs)).coerceAtLeast(0)
        }
        val steps = state.schedule.steps
        var total = PhoneFlowEngine.remaining(state, now)
        for (offset in 1..steps.size) {
            val next = steps[(state.index + offset) % steps.size]
            if (next.kind == ActivityKind.SHORT_BREAK) return total
            total = Math.addExact(total, next.durationSeconds * 1000L)
        }
        return null
    }
}
