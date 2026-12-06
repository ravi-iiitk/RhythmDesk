package app.rhythmdesk.mobile

import java.time.ZoneId

/** A fresh, authenticated laptop timer observation. */
data class LaptopTimerSnapshot(
    val scheduleId: String, val phase: String, val flowStepIndex: Int?,
    val remainingMs: Long, val paused: Boolean, val receivedAt: Long,
    val phaseStartedAt: Long = 0, val flowStale: Boolean = false,
    val flowStepId: String? = null, val flowStepDurationSeconds: Int? = null,
)

object LaptopTimerFollow {
    private const val OWNER = "laptop-pause"
    private fun kind(phase: String): ActivityKind? = when (phase) {
        "sit" -> ActivityKind.SIT
        "stand" -> ActivityKind.STAND
        "sit-to-stand-transition" -> ActivityKind.SIT_TO_STAND
        "stand-to-sit-transition" -> ActivityKind.STAND_TO_SIT
        "short-break" -> ActivityKind.SHORT_BREAK
        "custom" -> ActivityKind.CUSTOM
        else -> null
    }
    private fun breakKind(phase: String): BreakKind? = when (phase) {
        "short-break" -> BreakKind.SHORT
        "long-break" -> BreakKind.LONG
        "mega-break" -> BreakKind.MEGA
        else -> null
    }
    private fun protectedActivity(state: PhoneFlowState): Boolean =
        state.manualRest != null || state.periodic.active != null || state.periodic.pending != null ||
            state.pendingShort != null || state.shortReturn != null || state.current.kind in setOf(
                ActivityKind.SHORT_BREAK, ActivityKind.SIT_TO_STAND, ActivityKind.STAND_TO_SIT
            ) || state.current.kind == ActivityKind.CUSTOM && state.current.showOverlay

    private fun inBreakGap(state: PhoneFlowState, kind: BreakKind): Boolean {
        val progress = state.periodic.progress
        val previous = when (kind) {
            BreakKind.SHORT -> maxOf(progress.lastLongMs, progress.lastMegaMs)
            BreakKind.LONG -> maxOf(progress.lastShortMs, progress.lastMegaMs)
            BreakKind.MEGA -> maxOf(progress.lastShortMs, progress.lastLongMs)
        }
        return previous > 0 && progress.workMs >= previous && progress.workMs - previous < state.schedule.minimumBreakGapMinutes * 60_000L
    }

    private fun targetIndex(state: PhoneFlowState, laptop: LaptopTimerSnapshot): Int? {
        val target = kind(laptop.phase) ?: return null
        if (state.schedule.mode == ScheduleMode.FLOW_BASED) {
            val index = laptop.flowStepIndex ?: return null
            return index.takeIf { it in state.schedule.steps.indices && state.schedule.steps[it].kind == target &&
                (laptop.flowStepId == null || state.schedule.steps[it].id == laptop.flowStepId) &&
                (laptop.flowStepDurationSeconds == null || state.schedule.steps[it].durationSeconds == laptop.flowStepDurationSeconds) }
        }
        return state.schedule.steps.indexOfFirst { it.kind == target }.takeIf { it >= 0 }
    }

    /** Never interrupts a phone break, reminder, manual pause or another hold. */
    fun apply(state: PhoneFlowState, laptop: LaptopTimerSnapshot?, now: Long, enabled: Boolean, important: Boolean, protection: Boolean): PhoneFlowState {
        val fresh = laptop != null && now >= laptop.receivedAt && now - laptop.receivedAt <= 25_000 && laptop.remainingMs in 1..86_400_000
        val eligible = enabled && !important && fresh && laptop != null && !laptop.flowStale &&
            state.schedule.id == "laptop:${laptop.scheduleId}" && state.origin != RunOrigin.STANDALONE_REST
        var current = if (!eligible || laptop?.paused != true) PhoneTimerHold.release(state, OWNER, now) else state
        if (current.postponedPostureIndex != null && current.postponedPostureIndex != current.index && current.shortReturn == null) current = current.copy(postponedPostureIndex = null)
        if (!eligible || laptop == null) return current
        val occurrence = breakKind(laptop.phase)?.let { if (laptop.phaseStartedAt > 0) "${laptop.scheduleId}:${laptop.phase}:${laptop.phaseStartedAt}" else null }
        if (occurrence != null && (current.periodic.active == breakKind(laptop.phase) ||
                    laptop.phase == "short-break" && current.current.kind == ActivityKind.SHORT_BREAK)) {
            current = current.copy(followedLaptopBreak = occurrence)
        }
        if (current.holdOwners.any { it != OWNER } || protectedActivity(current) || PhoneProtectionPolicy.protected(current, protection)) return current
        if (laptop.paused) return if (current.paused) current else PhoneTimerHold.acquire(current, OWNER, now)
        if (current.paused) return current
        // Keep the user-selected continuation of the previous posture until its timer ends.
        if (current.postponedPostureIndex == current.index) return current
        val remaining = (laptop.remainingMs - (now - laptop.receivedAt)).coerceAtLeast(1)
        val zone = ZoneId.systemDefault()
        val breakType = breakKind(laptop.phase)
        if (breakType != null && (breakType != BreakKind.SHORT || current.schedule.mode == ScheduleMode.RULE_BASED)) {
            if (occurrence == null || occurrence == current.followedLaptopBreak || !current.schedule.breakFor(breakType).enabled || inBreakGap(current, breakType)) return current
            val duration = maxOf(remaining, current.schedule.breakFor(breakType).durationMinutes * 60_000L)
            val paused = PhoneFlowEngine.pause(current, now, zone)
            return paused.copy(periodic = paused.periodic.copy(active = breakType, endAt = now + duration),
                resumeAfterBreak = true, followedLaptopBreak = occurrence, lastAccountingAt = now)
        }
        val target = targetIndex(current, laptop) ?: return current
        if (target == current.index) {
            if (kotlin.math.abs(PhoneFlowEngine.remaining(current, now) - remaining) < 2_000) return current
            return current.copy(remainingMs = remaining, deadlineMs = now + remaining, lastAccountingAt = now)
        }
        if (laptop.phase == "short-break" && (occurrence == null || occurrence == current.followedLaptopBreak || inBreakGap(current, BreakKind.SHORT))) return current
        // If posture changed while disconnected, deliver the matching transition before joining the work step.
        val targetKind = current.schedule.steps[target].kind
        val transitionKind = when {
            current.current.kind == ActivityKind.SIT && targetKind == ActivityKind.STAND -> ActivityKind.SIT_TO_STAND
            current.current.kind == ActivityKind.STAND && targetKind == ActivityKind.SIT -> ActivityKind.STAND_TO_SIT
            else -> null
        }
        val transition = transitionKind?.let { type -> current.schedule.steps.indices.firstOrNull { i ->
            current.schedule.steps[i].kind == type && (i + 1) % current.schedule.steps.size == target
        } }
        val next = transition ?: target
        val step = current.schedule.steps[next]
        val safeDuration = step.durationSeconds * 1000L
        // A freshly presented break or transition runs its full configured duration.
        val duration = if (transition != null) safeDuration else if (step.kind == ActivityKind.SHORT_BREAK || step.kind == ActivityKind.SIT_TO_STAND || step.kind == ActivityKind.STAND_TO_SIT || step.kind == ActivityKind.CUSTOM && step.showOverlay) maxOf(remaining, safeDuration) else remaining
        return current.copy(index = next, remainingMs = duration, deadlineMs = now + duration, lastAccountingAt = now,
            followedLaptopBreak = if (step.kind == ActivityKind.SHORT_BREAK) occurrence else current.followedLaptopBreak)
    }
}
