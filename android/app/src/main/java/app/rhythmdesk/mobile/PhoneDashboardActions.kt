package app.rhythmdesk.mobile

import java.time.ZoneId

/** Dashboard resets never erase a due break, an active hold, or counted work. */
object PhoneDashboardActions {
    fun startAdHocBreak(state: PhoneFlowState, minutes: Int, now: Long, zone: ZoneId, protectionEnabled: Boolean): PhoneFlowResult {
        if (minutes !in 1..60 || blocked(state, protectionEnabled) || state.paused || state.manualRest != null || state.current.kind !in setOf(ActivityKind.SIT, ActivityKind.STAND)) return PhoneFlowResult.Denied(state, "An ad-hoc break is unavailable right now")
        val p = state.periodic.progress
        val other = maxOf(p.lastLongMs, p.lastMegaMs)
        if (other > 0 && p.workMs >= other && p.workMs - other < state.schedule.minimumBreakGapMinutes * 60_000L) return PhoneFlowResult.Denied(state, "The minimum gap between breaks has not passed")
        val periodic = state.periodic.copy(active = BreakKind.SHORT, endAt = Math.addExact(now, minutes * 60_000L))
        return PhoneFlowResult.Applied(PhoneFlowEngine.pause(state, now, zone).copy(periodic = periodic, resumeAfterBreak = true, lastAccountingAt = now))
    }
    fun startPending(state: PhoneFlowState, now: Long, zone: ZoneId, protectionEnabled: Boolean): PhoneFlowResult {
        if (state.holdSince != null || state.paused || state.manualRest != null || state.periodic.active != null || state.current.kind !in setOf(ActivityKind.SIT, ActivityKind.STAND) || PhoneProtectionPolicy.protected(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish the current protected activity first")
        val kind = state.periodic.pending ?: if (state.pendingShort != null) BreakKind.SHORT else return PhoneFlowResult.Denied(state, "No postponed break")
        val p = state.periodic.progress
        val other = when (kind) { BreakKind.SHORT -> maxOf(p.lastLongMs, p.lastMegaMs); BreakKind.LONG -> maxOf(p.lastShortMs, p.lastMegaMs); BreakKind.MEGA -> maxOf(p.lastShortMs, p.lastLongMs) }
        if (other > 0 && p.workMs >= other && p.workMs - other < state.schedule.minimumBreakGapMinutes * 60_000L) return PhoneFlowResult.Denied(state, "The minimum gap between breaks has not passed")
        if (state.periodic.pending != null) {
            val periodic = state.periodic.copy(pending = null, pendingUntil = null, active = kind, endAt = Math.addExact(now, state.schedule.breakFor(kind).durationMinutes * 60_000L))
            return PhoneFlowResult.Applied(PhoneFlowEngine.pause(state, now, zone).copy(periodic = periodic, resumeAfterBreak = true, lastAccountingAt = now))
        }
        val pending = state.pendingShort!!
        val restore = ShortBreakReturn(state.index, PhoneFlowEngine.remaining(state, now))
        val duration = state.schedule.steps[pending.index].durationSeconds * 1000L
        return PhoneFlowResult.Applied(state.copy(index = pending.index, remainingMs = duration, deadlineMs = Math.addExact(now, duration), pendingShort = null, shortReturn = restore, lastAccountingAt = now))
    }
    private fun blocked(state: PhoneFlowState, protectionEnabled: Boolean): Boolean =
        state.holdSince != null || state.periodic.active != null || state.periodic.pending != null ||
            state.pendingShort != null || state.current.kind == ActivityKind.SHORT_BREAK ||
            PhoneProtectionPolicy.protected(state, protectionEnabled)

    fun applyFlowOrder(state: PhoneFlowState, saved: ScheduleDefinition?, now: Long, protectionEnabled: Boolean): PhoneFlowResult {
        if (blocked(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the active or pending break first")
        if (saved == null || saved.id != state.schedule.id || saved.mode != ScheduleMode.FLOW_BASED || state.schedule.mode != ScheduleMode.FLOW_BASED || saved.steps.size != state.schedule.steps.size || saved.steps.toSet() != state.schedule.steps.toSet() || saved.steps == state.schedule.steps)
            return PhoneFlowResult.Denied(state, "No compatible new flow order is available")
        val first = saved.steps.first().durationSeconds * 1_000L
        return PhoneFlowResult.Applied(state.copy(schedule = state.schedule.copy(steps = saved.steps), index = 0, remainingMs = first, deadlineMs = Math.addExact(now, first), waitingForNext = false, lastAccountingAt = now, shortReturn = null))
    }

    fun reorderFlow(state: PhoneFlowState, reverse: Boolean, now: Long, protectionEnabled: Boolean): PhoneFlowResult {
        if (state.schedule.mode != ScheduleMode.FLOW_BASED) return PhoneFlowResult.Denied(state, "Flow order is unavailable")
        val steps = if (reverse) PhoneFlowOrder.reverse(state.schedule.steps) else PhoneFlowOrder.shuffle(state.schedule.steps)
        return applyFlowOrder(state, steps?.let { state.schedule.copy(steps = it) }, now, protectionEnabled)
    }

    fun resetSession(state: PhoneFlowState, now: Long, protectionEnabled: Boolean): PhoneFlowResult {
        if (blocked(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the active or pending break first")
        val remaining = state.schedule.steps.first().durationSeconds * 1_000L
        return PhoneFlowResult.Applied(state.copy(
            index = 0,
            remainingMs = remaining,
            deadlineMs = Math.addExact(now, remaining),
            waitingForNext = false,
            periodic = state.periodic.copy(progress = BreakProgressState(0)),
            lastAccountingAt = now,
            shortReturn = null,
        ))
    }

    fun resetLimits(state: PhoneFlowState, protectionEnabled: Boolean): PhoneFlowResult {
        if (blocked(state, protectionEnabled)) return PhoneFlowResult.Denied(state, "Finish or resolve the active or pending break first")
        return PhoneFlowResult.Applied(state.copy(
            shortSkips = 0,
            shortPostpones = 0,
            transitionPostpones = 0,
            periodic = state.periodic.copy(longUsage = BreakUsage(), megaUsage = BreakUsage(), shortUsage = BreakUsage()),
        ))
    }
    fun resetCounters(state: PhoneFlowState, now: Long, zone: ZoneId, protectionEnabled: Boolean): PhoneFlowResult {
        val limits = resetLimits(state, protectionEnabled)
        if (limits !is PhoneFlowResult.Applied) return limits
        val day = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return PhoneFlowResult.Applied(limits.state.copy(periodic = limits.state.periodic.copy(progress = BreakProgressState(0)), completedBreaks = PhoneCompletedBreaks(day, now, activityTrackingStartedAt = now), lastAccountingAt = now))
    }
}
