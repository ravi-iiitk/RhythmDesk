package app.rhythmdesk.mobile

enum class BreakKind(val priority: Int) { SHORT(1), LONG(2), MEGA(3) }
enum class ConflictAction { ALLOW, SKIP, MERGE, REPLACE }
data class BreakRule(val enabled: Boolean, val intervalMs: Long) { init { require(intervalMs > 0) } }
data class BreakProgressState(val workMs: Long, val lastShortMs: Long = 0, val lastLongMs: Long = 0, val lastMegaMs: Long = 0) {
    init { require(workMs >= 0 && lastShortMs >= 0 && lastLongMs >= 0 && lastMegaMs >= 0) }
    fun completed(kind: BreakKind): BreakProgressState = when (kind) {
        BreakKind.SHORT -> copy(lastShortMs = workMs)
        BreakKind.LONG -> copy(lastLongMs = workMs)
        BreakKind.MEGA -> copy(lastMegaMs = workMs, lastLongMs = workMs, lastShortMs = workMs)
    }
}

object BreakScheduling {
    fun conflict(active: BreakKind?, pending: BreakKind?, incoming: BreakKind): ConflictAction = when {
        active != null -> ConflictAction.SKIP
        pending == incoming -> ConflictAction.MERGE
        pending != null && incoming.priority > pending.priority -> ConflictAction.REPLACE
        pending != null -> ConflictAction.SKIP
        else -> ConflictAction.ALLOW
    }
    private fun inGap(now: Long, previous: Long, gap: Long): Boolean = gap > 0 && previous > 0 && now >= previous && now - previous < gap
    fun due(state: BreakProgressState, short: BreakRule, long: BreakRule, mega: BreakRule, gapMs: Long, flowMode: Boolean, isWorkPhase: Boolean): BreakKind? {
        require(gapMs >= 0)
        if (!isWorkPhase) return null
        val work = state.workMs
        if (mega.enabled && work - state.lastMegaMs >= mega.intervalMs) {
            return if (inGap(work, maxOf(state.lastShortMs, state.lastLongMs), gapMs)) null else BreakKind.MEGA
        }
        if (long.enabled && work - state.lastLongMs >= long.intervalMs) {
            return if (inGap(work, maxOf(state.lastShortMs, state.lastMegaMs), gapMs)) null else BreakKind.LONG
        }
        if (!flowMode && short.enabled && work - state.lastShortMs >= short.intervalMs) {
            return if (inGap(work, maxOf(state.lastLongMs, state.lastMegaMs), gapMs)) null else BreakKind.SHORT
        }
        return null
    }
}
