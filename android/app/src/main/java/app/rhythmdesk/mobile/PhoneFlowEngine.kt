package app.rhythmdesk.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A single flow run. The schedule snapshot prevents edits from changing an activity mid-run. */
data class PhoneFlowState(
    val schedule: ScheduleDefinition,
    val index: Int,
    val remainingMs: Long,
    val deadlineMs: Long?,
    val usageDay: LocalDate,
    val shortSkips: Int = 0,
    val origin: RunOrigin = RunOrigin.MANUAL,
    val periodic: PeriodicBreakState = PeriodicBreakState(),
    val lastAccountingAt: Long? = null,
    val resumeAfterBreak: Boolean = false,
    val holdSince: Long? = null,
    val holdOwners: Set<String> = emptySet(),
    val shortPostpones: Int = 0,
    val pendingShort: PendingShortBreak? = null,
    val shortReturn: ShortBreakReturn? = null,
    val transitionPostpones: Int = 0,
    val manualRest: PhoneManualRest? = null,
    val completedBreaks: PhoneCompletedBreaks? = null,
    val followedLaptopBreak: String? = null,
    val waitingForNext: Boolean = false,
    val postponedPostureIndex: Int? = null,
) {
    init {
        require(index in schedule.steps.indices && remainingMs >= 0 && shortSkips >= 0 && shortPostpones >= 0 && transitionPostpones >= 0)
        require(postponedPostureIndex == null || postponedPostureIndex in schedule.steps.indices)
        require((holdSince == null) == holdOwners.isEmpty() && holdOwners.all { it.isNotBlank() })
        require(pendingShort == null || pendingShort.index in schedule.steps.indices && schedule.steps[pendingShort.index].kind == ActivityKind.SHORT_BREAK)
        require((pendingShort == null && periodic.pending == null) || schedule.steps.any { it.kind != ActivityKind.SHORT_BREAK })
        require(shortReturn == null || shortReturn.index in schedule.steps.indices && current.kind == ActivityKind.SHORT_BREAK && shortReturn.remainingMs >= 0)
    }
    val current: ActivityDefinition get() = schedule.steps[index]
    val paused: Boolean get() = deadlineMs == null
}

sealed class PhoneFlowResult {
    data class Applied(val state: PhoneFlowState) : PhoneFlowResult()
    data class Denied(val state: PhoneFlowState, val reason: String) : PhoneFlowResult()
}

/** Pure flow rules. Android service, screen blocking and long/mega break scheduling are separate. */
object PhoneFlowEngine {
    private fun day(now: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private fun duration(step: ActivityDefinition): Long = step.durationSeconds.toLong() * 1000
    fun resetDay(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowState {
        val today = day(now, zone)
        return if (state.usageDay == today) state else state.copy(usageDay = today, shortSkips = 0, shortPostpones = 0, transitionPostpones = 0, periodic = state.periodic.copy(longUsage = BreakUsage(), megaUsage = BreakUsage(), shortUsage = BreakUsage()))
    }
    fun start(schedule: ScheduleDefinition, now: Long, zone: ZoneId): PhoneFlowState {
        require(schedule.steps.isNotEmpty())
        val first = duration(schedule.steps.first())
        return PhoneFlowState(schedule, 0, first, Math.addExact(now, first), day(now, zone), lastAccountingAt = now)
    }
    fun remaining(state: PhoneFlowState, now: Long): Long = state.deadlineMs?.let { (it - minOf(now, state.holdSince ?: now)).coerceAtLeast(0) } ?: state.remainingMs
    fun pause(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowState {
        val current = advance(state, now, zone)
        return current.copy(remainingMs = remaining(current, now), deadlineMs = null, waitingForNext = false)
    }
    fun resume(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowState {
        val current = advance(state, now, zone)
        return if (!current.paused) current else current.copy(deadlineMs = Math.addExact(now, current.remainingMs), waitingForNext = false)
    }
    fun restart(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowState {
        val current = advance(state, now, zone)
        val remaining = duration(current.current)
        return current.copy(remainingMs = remaining, deadlineMs = Math.addExact(now, remaining), waitingForNext = false)
    }
    fun advance(state: PhoneFlowState, now: Long, zone: ZoneId, suppressFlowShort: Boolean = false): PhoneFlowState {
        val current = resetDay(state, now, zone)
        var deadline = current.deadlineMs ?: return current
        if (now < deadline) return current
        var index = current.index
        val suppressShort = (suppressFlowShort || current.pendingShort != null || current.periodic.pending != null) && current.schedule.steps.any { it.kind != ActivityKind.SHORT_BREAK }
        val activeIndices = current.schedule.steps.indices.filter { !suppressShort || current.schedule.steps[it].kind != ActivityKind.SHORT_BREAK }
        fun nextIndex(value: Int): Int {
            for (offset in 1..current.schedule.steps.size) {
                val candidate = (value + offset) % current.schedule.steps.size
                if (candidate in activeIndices) return candidate
            }
            return value
        }
        if (!current.schedule.autoStartNext) {
            index = nextIndex(index)
            return current.copy(index = index, remainingMs = duration(current.schedule.steps[index]), deadlineMs = null, waitingForNext = true)
        }
        val cycle = activeIndices.sumOf { duration(current.schedule.steps[it]) }
        if (now - deadline >= cycle) deadline += ((now - deadline) / cycle) * cycle
        do {
            index = nextIndex(index)
            deadline += duration(current.schedule.steps[index])
        } while (deadline <= now)
        return current.copy(index = index, remainingMs = deadline - now, deadlineMs = deadline)
    }
    fun skip(state: PhoneFlowState, now: Long, zone: ZoneId): PhoneFlowResult {
        val current = advance(state, now, zone)
        if (current.schedule.transitionStrict(current.current.kind) || current.current.kind == ActivityKind.CUSTOM && current.current.strict && current.current.showOverlay) return PhoneFlowResult.Denied(current, "This protected activity cannot be skipped.")
        val isBreak = current.current.kind == ActivityKind.SHORT_BREAK
        if (isBreak) {
            val options = current.schedule.shortBreak.policy()
            if (!BreakPolicy.actions(options, BreakUsage(current.shortSkips, 0)).canSkip) return PhoneFlowResult.Denied(current, "Short break skip is disabled or the daily limit has been reached.")
        } else if (current.schedule.disableActivitySkip) return PhoneFlowResult.Denied(current, "Activity skip is disabled for this schedule.")
        val index = (current.index + 1) % current.schedule.steps.size
        val nextDuration = duration(current.schedule.steps[index])
        return PhoneFlowResult.Applied(current.copy(index = index, remainingMs = nextDuration, deadlineMs = if (current.schedule.autoStartNext && !current.paused) Math.addExact(now, nextDuration) else null, waitingForNext = !current.schedule.autoStartNext && (!current.paused || current.waitingForNext), shortSkips = current.shortSkips + if (isBreak) 1 else 0))
    }
}
