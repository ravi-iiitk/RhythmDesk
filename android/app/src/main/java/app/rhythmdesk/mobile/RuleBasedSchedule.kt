package app.rhythmdesk.mobile

/** The work/transition cycle of a rule-based schedule. Breaks interrupt it separately. */
object RuleBasedSchedule {
    fun workCycle(sitMinutes: Int, standMinutes: Int, upSeconds: Int, downSeconds: Int): List<ActivityDefinition> {
        require(sitMinutes > 0 && standMinutes > 0 && upSeconds > 0 && downSeconds > 0)
        return listOf(
            ActivityDefinition("rule-sit", ActivityKind.SIT, Math.multiplyExact(sitMinutes, 60)),
            ActivityDefinition("rule-stand-up", ActivityKind.SIT_TO_STAND, upSeconds),
            ActivityDefinition("rule-stand", ActivityKind.STAND, Math.multiplyExact(standMinutes, 60)),
            ActivityDefinition("rule-sit-down", ActivityKind.STAND_TO_SIT, downSeconds),
        )
    }
}
