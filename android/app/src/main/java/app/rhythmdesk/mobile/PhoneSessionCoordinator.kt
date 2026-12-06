package app.rhythmdesk.mobile

import java.time.ZoneId

/** Reconciles counted work and interrupts a flow with a due long or mega break. */
object PhoneSessionCoordinator {
    fun advance(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowState {
        var current = state
        if (current.origin != RunOrigin.STANDALONE_REST) {
            val stats = current.completedBreaks ?: PhoneCompletedBreaks(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), now)
            current = current.copy(completedBreaks = if (stats.activityTrackingStartedAt == null) stats.copy(activityTrackingStartedAt = now) else stats)
        }
        var cursor = minOf(current.lastAccountingAt ?: now, now)
        while (cursor < now) {
            val nextDay = java.time.Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(now, nextDay)
            current = advanceSlice(current, end, zone, now)
            cursor = end
        }
        return advanceSlice(current, now, zone, now)
    }
    private fun advanceSlice(state: PhoneFlowState, now: Long, zone: ZoneId, recoveryNow: Long): PhoneFlowState {
        var current = PhoneFlowEngine.resetDay(state, now, zone)
        val rest = current.manualRest
        if (rest != null && now >= rest.endAt) {
            current = PhoneTimerHold.release(current.copy(manualRest = null), "manual-rest", rest.endAt)
        }
        if (current.holdSince != null) return current
        val active = current.periodic.active
        if (active != null) {
            val end = current.periodic.endAt!!
            if (now < end) return current
            val finished = PeriodicBreakController.finish(current.periodic, current.schedule, end) as PeriodicBreakResult.Applied
            val completed = if (active == BreakKind.SHORT) current.completedBreaks?.recordShort(1, end, zone) else current.completedBreaks?.record(active, end, zone)
            current = current.copy(periodic = finished.state, lastAccountingAt = end, completedBreaks = completed)
            if (current.resumeAfterBreak) current = PhoneFlowEngine.resume(current, end, zone)
            current = current.copy(resumeAfterBreak = false)
        }
        val shortReturn = current.shortReturn
        val shortEnd = current.deadlineMs
        if (shortReturn != null && shortEnd != null && now >= shortEnd) {
            val fromShort = minOf(current.lastAccountingAt ?: shortEnd, shortEnd)
            val countedShort = FlowWorkAccounting.account(current, fromShort, shortEnd)
            var progress = PeriodicBreakController.recordWork(current.periodic, countedShort.workMs)
            progress = PeriodicBreakController.recordShortBreak(progress)
            var stats = current.completedBreaks?.recordWork(countedShort.workMs, fromShort, zone)
            stats = stats?.recordShort(1, shortEnd, zone)
            current = current.copy(index = shortReturn.index, remainingMs = shortReturn.remainingMs, deadlineMs = Math.addExact(shortEnd, shortReturn.remainingMs), shortReturn = null, periodic = progress, lastAccountingAt = shortEnd, completedBreaks = stats)
        }
        val from = minOf(current.lastAccountingAt ?: now, now)
        current = PhoneFlowEngine.advance(current, from, zone)
        val advanced = advanceFlowWithSpacing(current, from, now, zone)
        current = advanced.state
        val isWork = !current.paused && (current.current.kind == ActivityKind.SIT || current.current.kind == ActivityKind.STAND)
        // A break discovered during recovery starts now, but the interrupted work
        // is frozen at the time it first became due. Do not assume an unseen
        // strict break was completed while the service was absent.
        val periodic = PeriodicBreakController.beginDue(current.periodic, current.schedule, advanced.until, isWork)
        if (periodic.active != null) {
            val resume = !current.paused
            val started = periodic.copy(endAt = Math.addExact(recoveryNow, current.schedule.breakFor(periodic.active).durationMinutes * 60_000L))
            current = PhoneFlowEngine.pause(current, advanced.until, zone).copy(periodic = started, pendingShort = null, resumeAfterBreak = resume, lastAccountingAt = recoveryNow)
        } else if (current.pendingShort?.let { current.periodic.pending == null && isWork && now >= it.until } == true) {
            val lastBig = maxOf(current.periodic.progress.lastLongMs, current.periodic.progress.lastMegaMs)
            val gap = current.schedule.minimumBreakGapMinutes * 60_000L
            val inGap = lastBig > 0 && current.periodic.progress.workMs >= lastBig && current.periodic.progress.workMs - lastBig < gap
            if (!inGap) {
                val pending = current.pendingShort!!
                val restore = ShortBreakReturn(current.index, PhoneFlowEngine.remaining(current, now))
                val duration = current.schedule.steps[pending.index].durationSeconds.toLong() * 1000
                current = current.copy(index = pending.index, remainingMs = duration, deadlineMs = Math.addExact(now, duration), pendingShort = null, shortReturn = restore, lastAccountingAt = now)
            }
        }
        return current
    }

    /** Apply spacing at each activity boundary, including boundaries crossed while the app slept. */
    private data class FlowAdvance(val state: PhoneFlowState, val until: Long)
    private fun advanceFlowWithSpacing(state: PhoneFlowState, from: Long, now: Long, zone: ZoneId): FlowAdvance {
        var current = state
        var cursor = from
        fun recordStats(result: FlowWorkAccounting.Result, start: Long, end: Long) {
            var stats = current.completedBreaks?.recordWork(result.workMs, start, zone)
            val last = result.lastShortCompletedAt
            if (last != null && result.shortCompletions > 0 && stats?.activityTrackingStartedAt?.let { start >= it } == true) {
                val startDay = java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
                val endDay = java.time.Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
                if (last == end && endDay > startDay) {
                    stats = stats?.recordShort(result.shortCompletions - 1, end - 1, zone)
                    stats = stats?.recordShort(1, end, zone)
                } else stats = stats?.recordShort(result.shortCompletions, last, zone)
            }
            current = current.copy(completedBreaks = stats)
        }
        fun accountUntil(end: Long, suppress: Boolean) {
            val counted = FlowWorkAccounting.account(current, cursor, end, suppress)
            recordStats(counted, cursor, end)
            val previous = current.periodic.progress.workMs
            var periodic = PeriodicBreakController.recordWork(current.periodic, counted.workMs)
            counted.lastShortCompletionWorkMs?.let { periodic = periodic.copy(progress = periodic.progress.copy(lastShortMs = Math.addExact(previous, it))) }
            current = PhoneFlowEngine.advance(current.copy(periodic = periodic), end, zone, suppress)
            cursor = end
        }
        while (cursor < now && !current.paused) {
            val deadline = current.deadlineMs!!
            val progress = current.periodic.progress
            val schedule = current.schedule
            val gap = schedule.minimumBreakGapMinutes * 60_000L
            val lastBig = maxOf(progress.lastLongMs, progress.lastMegaMs)
            val inGap = lastBig > 0 && progress.workMs >= lastBig && progress.workMs - lastBig < gap
            val longDue = schedule.longBreak.enabled && progress.workMs - progress.lastLongMs >= schedule.longBreak.intervalMinutes * 60_000L
            val megaDue = schedule.megaBreak.enabled && progress.workMs - progress.lastMegaMs >= schedule.megaBreak.intervalMinutes * 60_000L
            val suppress = inGap || longDue || megaDue
            val workPhase = current.current.kind == ActivityKind.SIT || current.current.kind == ActivityKind.STAND
            if (workPhase) {
                // Within a work step the accounted work and pending deadline are
                // monotonic. Find the first millisecond at which a periodic break
                // is eligible, without iterating through every second of sleep.
                val end = minOf(now, deadline - 1)
                fun dueAt(at: Long): Boolean {
                    val simulated = current.periodic.copy(progress = progress.copy(workMs = Math.addExact(progress.workMs, at - cursor)))
                    return PeriodicBreakController.beginDue(simulated, schedule, at, true).active != null
                }
                if (end >= cursor && dueAt(end)) {
                    var low = cursor
                    var high = end
                    while (low < high) {
                        val middle = low + (high - low) / 2
                        if (dueAt(middle)) high = middle else low = middle + 1
                    }
                    accountUntil(low, suppress)
                    return FlowAdvance(current.copy(lastAccountingAt = low), low)
                }
            }
            // If no policy can become active in this interval, use the engine's cycle jump.
            if (!suppress) {
                val projected = FlowWorkAccounting.account(current, cursor, now)
                val endWork = Math.addExact(progress.workMs, projected.workMs)
                val reachesLong = schedule.longBreak.enabled && endWork - progress.lastLongMs >= schedule.longBreak.intervalMinutes * 60_000L
                val reachesMega = schedule.megaBreak.enabled && endWork - progress.lastMegaMs >= schedule.megaBreak.intervalMinutes * 60_000L
                val reachesShort = schedule.mode == ScheduleMode.RULE_BASED && schedule.shortBreak.enabled && endWork - progress.lastShortMs >= schedule.shortBreak.intervalMinutes * 60_000L
                if (!reachesLong && !reachesMega && !reachesShort) {
                    accountUntil(now, false)
                    break
                }
            }
            val boundary = minOf(now, deadline)
            val counted = FlowWorkAccounting.account(current, cursor, boundary)
            recordStats(counted, cursor, boundary)
            val previous = current.periodic.progress.workMs
            var periodic = PeriodicBreakController.recordWork(current.periodic, counted.workMs)
            counted.lastShortCompletionWorkMs?.let { periodic = periodic.copy(progress = periodic.progress.copy(lastShortMs = Math.addExact(previous, it))) }
            current = current.copy(periodic = periodic)
            cursor = boundary
            if (boundary == deadline) {
                val p = current.periodic.progress
                val recent = maxOf(p.lastLongMs, p.lastMegaMs)
                val blockShort = recent > 0 && p.workMs >= recent && p.workMs - recent < gap ||
                    schedule.longBreak.enabled && p.workMs - p.lastLongMs >= schedule.longBreak.intervalMinutes * 60_000L ||
                    schedule.megaBreak.enabled && p.workMs - p.lastMegaMs >= schedule.megaBreak.intervalMinutes * 60_000L
                current = PhoneFlowEngine.advance(current, boundary, zone, blockShort)
            }
        }
        return FlowAdvance(current.copy(lastAccountingAt = now), now)
    }
    fun resumeFlowAfterBreak(state: PhoneFlowState, periodic: PeriodicBreakState, now: Long, zone: ZoneId): PhoneFlowState {
        val current = state.copy(periodic = periodic, lastAccountingAt = now)
        return if (state.resumeAfterBreak) PhoneFlowEngine.resume(current, now, zone).copy(resumeAfterBreak = false) else current.copy(resumeAfterBreak = false)
    }
}
