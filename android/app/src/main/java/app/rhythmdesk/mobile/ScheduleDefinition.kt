package app.rhythmdesk.mobile

import java.time.LocalTime

enum class ScheduleMode { RULE_BASED, FLOW_BASED }
enum class ActivityKind { SIT, STAND, SIT_TO_STAND, STAND_TO_SIT, SHORT_BREAK, CUSTOM }
data class ActivityDefinition(val id: String, val kind: ActivityKind, val durationSeconds: Int, val label: String = "", val showOverlay: Boolean = false, val allowPause: Boolean = false, val strict: Boolean = false, val countsAsWork: Boolean = false, val color: String = "", val message: String = "") {
    init { require(id.isNotBlank() && durationSeconds > 0) }
}
data class BreakDefinition(val enabled: Boolean, val intervalMinutes: Int, val durationMinutes: Int, val strict: Boolean, val allowSkip: Boolean, val maxSkips: Int, val allowPostpone: Boolean, val maxPostpones: Int, val postponeMinutes: Set<Int>) {
    init { require(intervalMinutes > 0 && durationMinutes > 0 && maxSkips >= 0 && maxPostpones >= 0 && postponeMinutes.all { it > 0 }) }
    fun policy(): BreakOptions = BreakOptions(enabled, strict, allowSkip, maxSkips, allowPostpone, maxPostpones, postponeMinutes)
}
data class ScheduleDefinition(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val days: Set<Int>,
    val start: LocalTime,
    val end: LocalTime,
    val priority: Int,
    val createdAt: Long,
    val mode: ScheduleMode,
    val steps: List<ActivityDefinition>,
    val sitMinutes: Int,
    val standMinutes: Int,
    val sitToStandSeconds: Int,
    val standToSitSeconds: Int,
    val shortBreak: BreakDefinition,
    val longBreak: BreakDefinition,
    val megaBreak: BreakDefinition,
    val megaName: String,
    val minimumBreakGapMinutes: Int,
    val transitionsCountAsWork: Boolean,
    val shortBreaksCountAsWork: Boolean,
    val strictActivities: Boolean,
    val disableActivitySkip: Boolean,
    val allowTransitionPostpone: Boolean,
    val transitionMaxPostpones: Int,
    val transitionPostponeMinutes: Set<Int>,
    val autoStartNext: Boolean,
    val sitToStandStrict: Boolean? = null,
    val standToSitStrict: Boolean? = null,
    val focusSessions: List<DisciplineRule> = emptyList(),
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && name.length <= 120 && start != end && days.all { it in 0..6 })
        require(sitMinutes > 0 && standMinutes > 0 && sitToStandSeconds > 0 && standToSitSeconds > 0)
        require(minimumBreakGapMinutes >= 0 && transitionMaxPostpones >= 0 && transitionPostponeMinutes.all { it > 0 })
        require(mode != ScheduleMode.FLOW_BASED || steps.isNotEmpty())
        require(steps.map { it.id }.toSet().size == steps.size)
        require(focusSessions.map { it.id }.toSet().size == focusSessions.size)
    }
    fun schedule(): WorkSchedule = WorkSchedule(id, name, days, start, end, priority, createdAt, enabled)
    fun transitionStrict(kind: ActivityKind): Boolean = when (kind) {
        ActivityKind.SIT_TO_STAND -> sitToStandStrict ?: strictActivities
        ActivityKind.STAND_TO_SIT -> standToSitStrict ?: strictActivities
        else -> false
    }
    fun breakRules(): Triple<BreakRule, BreakRule, BreakRule> = Triple(
        BreakRule(shortBreak.enabled, shortBreak.intervalMinutes * 60_000L),
        BreakRule(longBreak.enabled, longBreak.intervalMinutes * 60_000L),
        BreakRule(megaBreak.enabled, megaBreak.intervalMinutes * 60_000L),
    )
}
