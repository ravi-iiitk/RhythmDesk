package app.rhythmdesk.mobile

internal data class PhoneObservedEvent(val category: String, val text: String)

/** Report only a boundary observed by the service, not inferred activity during a long absence. */
internal object PhoneLogTransitions {
    fun completed(before: PhoneFlowState, after: PhoneFlowState, now: Long): PhoneObservedEvent? {
        if (before.schedule.id != after.schedule.id || before.holdSince != null || before.manualRest != null) return null
        val kind = before.periodic.active
        if (kind != null) {
            val deadline = before.periodic.endAt ?: return null
            if (after.periodic.active != kind && now >= deadline && now - deadline <= 3_000) {
                val label = when (kind) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> before.schedule.megaName }
                return PhoneObservedEvent("Breaks", "$label completed")
            }
            return null
        }
        val deadline = before.deadlineMs ?: return null
        if (now < deadline || now - deadline > 3_000 || before.index == after.index && !after.waitingForNext) return null
        val isBreak = before.current.kind == ActivityKind.SHORT_BREAK
        return PhoneObservedEvent(if (isBreak) "Breaks" else "Activities", "${before.current.displayLabel()} completed")
    }
}
