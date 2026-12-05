package app.rhythmdesk.mobile

data class PeriodicBreakState(
    val progress: BreakProgressState = BreakProgressState(0),
    val active: BreakKind? = null,
    val endAt: Long? = null,
    val pending: BreakKind? = null,
    val pendingUntil: Long? = null,
    val longUsage: BreakUsage = BreakUsage(),
    val megaUsage: BreakUsage = BreakUsage(),
) {
    init {
        require((active == null) == (endAt == null) && (pending == null) == (pendingUntil == null))
        require(active != BreakKind.SHORT && pending != BreakKind.SHORT)
        require(active == null || pending == null)
    }
}
sealed class PeriodicBreakResult {
    data class Applied(val state: PeriodicBreakState) : PeriodicBreakResult()
    data class Denied(val state: PeriodicBreakState, val reason: String) : PeriodicBreakResult()
}

/** Break arbitration only; the timer must supply actual counted work and pause the underlying activity. */
object PeriodicBreakController {
    private fun definition(schedule: ScheduleDefinition, kind: BreakKind): BreakDefinition = when (kind) {
        BreakKind.LONG -> schedule.longBreak
        BreakKind.MEGA -> schedule.megaBreak
        BreakKind.SHORT -> error("Flow short breaks are controlled by the flow")
    }
    private fun usage(state: PeriodicBreakState, kind: BreakKind): BreakUsage = if (kind == BreakKind.MEGA) state.megaUsage else state.longUsage
    private fun withUsage(state: PeriodicBreakState, kind: BreakKind, value: BreakUsage): PeriodicBreakState = if (kind == BreakKind.MEGA) state.copy(megaUsage = value) else state.copy(longUsage = value)
    fun recordWork(state: PeriodicBreakState, countedMs: Long): PeriodicBreakState {
        require(countedMs >= 0 && state.active == null)
        return state.copy(progress = state.progress.copy(workMs = Math.addExact(state.progress.workMs, countedMs)))
    }
    fun recordShortBreak(state: PeriodicBreakState): PeriodicBreakState = state.copy(progress = state.progress.completed(BreakKind.SHORT))
    fun beginDue(state: PeriodicBreakState, schedule: ScheduleDefinition, now: Long, isWorkPhase: Boolean): PeriodicBreakState {
        if (state.active != null || !isWorkPhase) return state
        val rules = schedule.breakRules()
        val due = BreakScheduling.due(state.progress, rules.first, rules.second, rules.third, schedule.minimumBreakGapMinutes * 60_000L, true, true)
        val candidate = when {
            state.pending == null -> due
            due != null && due.priority > state.pending.priority -> due
            now >= state.pendingUntil!! && due == state.pending -> state.pending
            else -> null
        } ?: return state
        return state.copy(active = candidate, endAt = Math.addExact(now, definition(schedule, candidate).durationMinutes * 60_000L), pending = null, pendingUntil = null)
    }
    fun postpone(state: PeriodicBreakState, schedule: ScheduleDefinition, minutes: Int, now: Long): PeriodicBreakResult {
        val kind = state.active ?: return PeriodicBreakResult.Denied(state, "No active break")
        val used = usage(state, kind)
        if (minutes !in BreakPolicy.actions(definition(schedule, kind).policy(), used).postponeMinutes) return PeriodicBreakResult.Denied(state, "Postponement is unavailable or its daily limit has been reached")
        val pending = state.copy(active = null, endAt = null, pending = kind, pendingUntil = Math.addExact(now, minutes * 60_000L))
        return PeriodicBreakResult.Applied(withUsage(pending, kind, used.copy(postponesToday = used.postponesToday + 1)))
    }
    fun skip(state: PeriodicBreakState, schedule: ScheduleDefinition): PeriodicBreakResult {
        val kind = state.active ?: state.pending ?: return PeriodicBreakResult.Denied(state, "No break to skip")
        val used = usage(state, kind)
        if (!BreakPolicy.actions(definition(schedule, kind).policy(), used).canSkip) return PeriodicBreakResult.Denied(state, "Skip is unavailable or its daily limit has been reached")
        val cleared = state.copy(active = null, endAt = null, pending = null, pendingUntil = null, progress = state.progress.completed(kind))
        return PeriodicBreakResult.Applied(withUsage(cleared, kind, used.copy(skipsToday = used.skipsToday + 1)))
    }
    fun finish(state: PeriodicBreakState, schedule: ScheduleDefinition, now: Long): PeriodicBreakResult {
        val kind = state.active ?: return PeriodicBreakResult.Denied(state, "No active break")
        if (now < state.endAt!! && definition(schedule, kind).strict) return PeriodicBreakResult.Denied(state, "Strict break cannot be ended early")
        return PeriodicBreakResult.Applied(state.copy(active = null, endAt = null, progress = state.progress.completed(kind)))
    }
}
