package app.rhythmdesk.mobile

/** Pure timer state: deadlines use wall-clock milliseconds and survive UI recreation. */
data class FlowStep(val label: String, val durationMs: Long) {
    init { require(label.isNotBlank() && durationMs > 0) }
}

data class FlowState(
    val steps: List<FlowStep>,
    val index: Int,
    val remainingMs: Long,
    val deadlineMs: Long?,
) {
    init { require(steps.isNotEmpty() && index in steps.indices && remainingMs >= 0) }
    val current: FlowStep get() = steps[index]
    val paused: Boolean get() = deadlineMs == null
}

object FlowTimer {
    fun start(steps: List<FlowStep>, now: Long): FlowState {
        require(steps.isNotEmpty())
        return FlowState(steps, 0, steps[0].durationMs, now + steps[0].durationMs)
    }

    fun remaining(state: FlowState, now: Long): Long = state.deadlineMs?.let { (it - now).coerceAtLeast(0) } ?: state.remainingMs

    fun pause(state: FlowState, now: Long): FlowState {
        val current = advance(state, now)
        return current.copy(remainingMs = remaining(current, now), deadlineMs = null)
    }

    fun resume(state: FlowState, now: Long): FlowState = if (!state.paused) state else state.copy(deadlineMs = now + state.remainingMs)

    fun restart(state: FlowState, now: Long): FlowState {
        val current = advance(state, now)
        return current.copy(remainingMs = current.current.durationMs, deadlineMs = now + current.current.durationMs)
    }

    fun advance(state: FlowState, now: Long): FlowState {
        if (state.paused || state.deadlineMs == null || now < state.deadlineMs) return state
        // Reduce long gaps by whole cycles, then advance individual steps.
        var index = state.index
        var deadline = state.deadlineMs
        val cycle = state.steps.sumOf { it.durationMs }
        if (cycle > 0 && now - deadline >= cycle) deadline += ((now - deadline) / cycle) * cycle
        do {
            index = (index + 1) % state.steps.size
            deadline += state.steps[index].durationMs
        } while (deadline <= now)
        return state.copy(index = index, remainingMs = deadline - now, deadlineMs = deadline)
    }
}
