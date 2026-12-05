package app.rhythmdesk.mobile

/** Convert a saved flow to the limited preview timer. Policies are not enforced by this timer. */
object FlowPreview {
    fun steps(schedule: ScheduleDefinition): List<FlowStep> {
        require(schedule.mode == ScheduleMode.FLOW_BASED) { "Only flow schedules can be previewed." }
        return schedule.steps.map { step ->
            FlowStep(step.displayLabel(), step.durationSeconds.toLong() * 1000)
        }
    }
}

fun ActivityDefinition.displayLabel(): String = label.trim().ifEmpty { when (kind) {
    ActivityKind.SIT -> "Sitting work"
    ActivityKind.STAND -> "Standing work"
    ActivityKind.SIT_TO_STAND -> "Stand up"
    ActivityKind.STAND_TO_SIT -> "Sit down"
    ActivityKind.SHORT_BREAK -> "Short break"
    ActivityKind.CUSTOM -> "Custom activity"
} }
