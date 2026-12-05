package app.rhythmdesk.mobile

/** Changes only the saved flow; an active run keeps its original snapshot. */
object PhoneFlowOrder {
    fun reverse(steps: List<ActivityDefinition>): List<ActivityDefinition>? {
        if (steps.size < 2) return null
        val reversed = steps.reversed()
        val firstWork = reversed.indexOfFirst { it.kind in setOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.CUSTOM) }
        if (firstWork < 0) return null
        return reversed.drop(firstWork) + reversed.take(firstWork)
    }

    fun shuffle(steps: List<ActivityDefinition>): List<ActivityDefinition>? {
        val required = listOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.SIT_TO_STAND, ActivityKind.STAND_TO_SIT)
        if (required.any { kind -> steps.count { it.kind == kind } != 1 }) return null
        val sit = steps.single { it.kind == ActivityKind.SIT }
        val stand = steps.single { it.kind == ActivityKind.STAND }
        val up = steps.single { it.kind == ActivityKind.SIT_TO_STAND }
        val down = steps.single { it.kind == ActivityKind.STAND_TO_SIT }
        val prefix = if (steps.first().kind == ActivityKind.SIT) listOf(stand, down, sit, up) else listOf(sit, up, stand, down)
        return prefix + steps.filter { it.kind == ActivityKind.SHORT_BREAK } + steps.filter { it.kind == ActivityKind.CUSTOM }
    }
}
