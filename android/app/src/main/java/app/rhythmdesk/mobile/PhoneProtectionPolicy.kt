package app.rhythmdesk.mobile

/** Prevent ordinary timer controls from silently bypassing an opted-in strict break. */
object PhoneProtectionPolicy {
    fun strictBreak(state: PhoneFlowState, enabled: Boolean): Boolean {
        if (!enabled) return false
        return when (state.periodic.active) {
            BreakKind.LONG -> state.schedule.longBreak.strict
            BreakKind.MEGA -> state.schedule.megaBreak.strict
            else -> state.current.kind == ActivityKind.SHORT_BREAK && state.schedule.shortBreak.strict
        }
    }
}
