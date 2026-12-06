package app.rhythmdesk.mobile

/** A paired phone pauses with laptop Discipline or a lost connection, except during Important Time. */
object LaptopLinkHolds {
    const val DISCIPLINE = "laptop-discipline"
    const val OFFLINE = "laptop-offline"
    /** On service recovery, freeze from the last accounted instant until laptop state is known. */
    fun recover(state: PhoneFlowState, laptop: LaptopTimerSnapshot?, discipline: LaptopDiscipline?, now: Long, both: Boolean, important: Boolean, protectionEnabled: Boolean): PhoneFlowState {
        val fresh = laptop != null && now >= laptop.receivedAt && now - laptop.receivedAt <= 25_000 && !laptop.flowStale
        val holdAt = if (!fresh && state.holdSince == null) (state.lastAccountingAt ?: now).coerceAtMost(now) else now
        return apply(state, laptop, discipline, holdAt, both, important, protectionEnabled)
    }
    fun apply(state: PhoneFlowState, laptop: LaptopTimerSnapshot?, discipline: LaptopDiscipline?, now: Long, both: Boolean, important: Boolean, protectionEnabled: Boolean): PhoneFlowState {
        val follows = both && state.schedule.id.startsWith("laptop:") && state.origin != RunOrigin.STANDALONE_REST
        val activeDiscipline = follows && !important && discipline != null && now < discipline.endsAt
        val online = laptop != null && now >= laptop.receivedAt && now - laptop.receivedAt <= 25_000 && !laptop.flowStale
        val shouldPauseOffline = follows && !important && !activeDiscipline && !online
        var current = if (!activeDiscipline) PhoneTimerHold.release(state, DISCIPLINE, now) else state
        if (!shouldPauseOffline) current = PhoneTimerHold.release(current, OFFLINE, now)
        if (activeDiscipline || shouldPauseOffline || important || !follows) current = PhoneTimerHold.release(current, "laptop-pause", now)
        if (activeDiscipline) current = PhoneTimerHold.acquire(current, DISCIPLINE, now)
        if (shouldPauseOffline && !reconciliationProtected(current, protectionEnabled)) current = PhoneTimerHold.acquire(current, OFFLINE, now)
        return current
    }
}
