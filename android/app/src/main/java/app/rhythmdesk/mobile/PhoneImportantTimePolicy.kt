package app.rhythmdesk.mobile

object PhoneImportantTimePolicy {
    fun releaseOldAccessHolds(state: PhoneFlowState, now: Long): PhoneFlowState {
        var result = state
        for (owner in listOf("important-time", "break-important")) {
            if (owner in result.holdOwners) result = PhoneTimerHold.release(result, owner, now)
        }
        return result
    }
    fun holdForDiscipline(disciplineActive: Boolean, importantTimeActive: Boolean): Boolean = disciplineActive && !importantTimeActive
}
