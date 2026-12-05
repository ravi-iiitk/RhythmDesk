package app.rhythmdesk.mobile

/** Independent pause ownership: releasing one reason never cancels another or a manual pause. */
object PhoneTimerHold {
    fun acquire(state: PhoneFlowState, owner: String, now: Long): PhoneFlowState {
        require(owner.isNotBlank())
        if (owner in state.holdOwners) return state
        return state.copy(holdSince = state.holdSince ?: now, holdOwners = state.holdOwners + owner)
    }
    fun release(state: PhoneFlowState, owner: String, now: Long): PhoneFlowState {
        if (owner !in state.holdOwners) return state
        val remaining = state.holdOwners - owner
        if (remaining.isNotEmpty()) return state.copy(holdOwners = remaining)
        val duration = (now - state.holdSince!!).coerceAtLeast(0)
        val periodic = state.periodic.copy(endAt = state.periodic.endAt?.let { Math.addExact(it, duration) }, pendingUntil = state.periodic.pendingUntil?.let { Math.addExact(it, duration) })
        return state.copy(deadlineMs = state.deadlineMs?.let { Math.addExact(it, duration) }, periodic = periodic, pendingShort = state.pendingShort?.let { it.copy(until = Math.addExact(it.until, duration)) }, lastAccountingAt = now, holdSince = null, holdOwners = emptySet())
    }
}
