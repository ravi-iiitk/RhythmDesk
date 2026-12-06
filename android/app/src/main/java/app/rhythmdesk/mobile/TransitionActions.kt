package app.rhythmdesk.mobile

/** Continue the immediately preceding posture, then replay the same transition. */
object TransitionActions {
    fun postpone(state: PhoneFlowState, minutes: Int, now: Long): PhoneFlowResult {
        val sourceKind = when (state.current.kind) {
            ActivityKind.SIT_TO_STAND -> ActivityKind.SIT
            ActivityKind.STAND_TO_SIT -> ActivityKind.STAND
            else -> return PhoneFlowResult.Denied(state, "No posture transition is active")
        }
        if (state.paused || state.holdSince != null || state.periodic.active != null || !state.schedule.allowTransitionPostpone ||
            state.transitionPostpones >= state.schedule.transitionMaxPostpones || minutes !in state.schedule.transitionPostponeMinutes) {
            return PhoneFlowResult.Denied(state, "Transition postponement is unavailable or its daily limit has been reached")
        }
        val previous = (state.index - 1 + state.schedule.steps.size) % state.schedule.steps.size
        if (state.schedule.steps[previous].kind != sourceKind) return PhoneFlowResult.Denied(state, "The previous flow step is not the posture being continued")
        val duration = minutes * 60_000L
        return PhoneFlowResult.Applied(state.copy(index = previous, remainingMs = duration, deadlineMs = Math.addExact(now, duration), transitionPostpones = state.transitionPostpones + 1, lastAccountingAt = now, postponedPostureIndex = previous))
    }
}
