package app.rhythmdesk.mobile

/** Counts elapsed work in a flow without treating inactive time or excluded steps as work. */
object FlowWorkAccounting {
    data class Result(val workMs: Long, val lastShortCompletionWorkMs: Long?, val shortCompletions: Long = 0, val lastShortCompletedAt: Long? = null)
    private fun counts(schedule: ScheduleDefinition, step: ActivityDefinition): Boolean = when (step.kind) {
        ActivityKind.SIT, ActivityKind.STAND -> true
        ActivityKind.SIT_TO_STAND, ActivityKind.STAND_TO_SIT -> schedule.transitionsCountAsWork
        ActivityKind.SHORT_BREAK -> schedule.shortBreaksCountAsWork
        ActivityKind.CUSTOM -> step.countsAsWork
    }
    fun countedMs(state: PhoneFlowState, from: Long, to: Long): Long = account(state, from, to).workMs
    fun account(state: PhoneFlowState, from: Long, to: Long, suppressFlowShort: Boolean = false): Result {
        require(to >= from)
        val initialDeadline = state.deadlineMs ?: return Result(0, null)
        require(initialDeadline >= from) { "Flow state must be reconciled at the start of the interval" }
        if (to == from) return Result(0, null)
        val steps = state.schedule.steps
        val suppressShort = (suppressFlowShort || state.pendingShort != null || state.periodic.pending != null) && steps.any { it.kind != ActivityKind.SHORT_BREAK }
        val activeIndices = steps.indices.filter { !suppressShort || steps[it].kind != ActivityKind.SHORT_BREAK }
        fun nextIndex(value: Int): Int {
            for (offset in 1..steps.size) {
                val candidate = (value + offset) % steps.size
                if (candidate in activeIndices) return candidate
            }
            return value
        }
        var index = state.index
        var cursor = from
        var deadline = initialDeadline
        var total = 0L
        var lastShort: Long? = null
        var shortCompletions = 0L
        var lastShortAt: Long? = null
        while (cursor < to) {
            val until = minOf(to, deadline)
            if (counts(state.schedule, steps[index])) total = Math.addExact(total, until - cursor)
            cursor = until
            if (cursor == deadline && steps[index].kind == ActivityKind.SHORT_BREAK) {
                lastShort = total
                shortCompletions = Math.addExact(shortCompletions, 1)
                lastShortAt = cursor
            }
            if (cursor == to || !state.schedule.autoStartNext) break
            index = nextIndex(index)
            deadline = Math.addExact(deadline, steps[index].durationSeconds.toLong() * 1000)
            val cycleDuration = activeIndices.sumOf { steps[it].durationSeconds.toLong() * 1000 }
            val cycleWork = activeIndices.filter { counts(state.schedule, steps[it]) }.sumOf { steps[it].durationSeconds.toLong() * 1000 }
            val completeCycles = (to - cursor) / cycleDuration
            if (completeCycles > 0) {
                var cycleOffset = 0L
                var cycleTime = 0L
                var lastInCycle: Long? = null
                var lastTimeInCycle: Long? = null
                var cycleIndex = index
                repeat(activeIndices.size) {
                    val step = steps[cycleIndex]
                    if (counts(state.schedule, step)) cycleOffset += step.durationSeconds.toLong() * 1000
                    cycleTime = Math.addExact(cycleTime, step.durationSeconds.toLong() * 1000)
                    if (step.kind == ActivityKind.SHORT_BREAK) { lastInCycle = cycleOffset; lastTimeInCycle = cycleTime }
                    cycleIndex = nextIndex(cycleIndex)
                }
                lastInCycle?.let { lastShort = Math.addExact(total, Math.addExact(Math.multiplyExact(completeCycles - 1, cycleWork), it)) }
                lastTimeInCycle?.let { lastShortAt = Math.addExact(cursor, Math.addExact(Math.multiplyExact(completeCycles - 1, cycleDuration), it)) }
                val shortsPerCycle = activeIndices.count { steps[it].kind == ActivityKind.SHORT_BREAK }
                shortCompletions = Math.addExact(shortCompletions, Math.multiplyExact(completeCycles, shortsPerCycle.toLong()))
                total = Math.addExact(total, Math.multiplyExact(completeCycles, cycleWork))
                val jump = Math.multiplyExact(completeCycles, cycleDuration)
                cursor = Math.addExact(cursor, jump)
                deadline = Math.addExact(deadline, jump)
            }
        }
        return Result(total, lastShort, shortCompletions, lastShortAt)
    }
}
