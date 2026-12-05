package app.rhythmdesk.mobile

/** Prevent ordinary timer controls from silently bypassing an opted-in strict break. */
object PhoneProtectionPolicy {
    fun strictBreak(state: PhoneFlowState, enabled: Boolean): Boolean {
        if (!enabled) return false
        return when (state.periodic.active) {
            BreakKind.SHORT -> state.schedule.shortBreak.strict
            BreakKind.LONG -> state.schedule.longBreak.strict
            BreakKind.MEGA -> state.schedule.megaBreak.strict
            else -> state.current.kind == ActivityKind.SHORT_BREAK && state.schedule.shortBreak.strict
        }
    }
    fun strictTransition(state: PhoneFlowState, enabled: Boolean): Boolean = enabled && state.periodic.active == null &&
        state.schedule.transitionStrict(state.current.kind)
    fun strictCustom(state: PhoneFlowState, enabled: Boolean): Boolean = enabled && state.periodic.active == null && state.current.kind == ActivityKind.CUSTOM && state.current.strict && state.current.showOverlay
    fun protected(state: PhoneFlowState, enabled: Boolean): Boolean = enabled && state.manualRest?.strict == true || strictBreak(state, enabled) || strictTransition(state, enabled) || strictCustom(state, enabled)
}
