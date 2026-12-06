package app.rhythmdesk.mobile

/** Focus stays active while allowing only explicitly configured break actions in semi-strict mode. */
object ScheduledFocusActions {
    /** When sessions overlap, the stricter mode wins. Unknown saved modes stay strict. */
    fun effectiveMode(manualActive: Boolean, scheduledMode: String?, manualMode: String = "strict"): String? =
        if (!manualActive) scheduledMode else if (manualMode != "semi-strict" || scheduledMode == "strict") "strict" else "semi-strict"

    fun allows(mode: String?, action: String?, activeBreak: Boolean): Boolean {
        if (mode == null) return true
        return when (action) {
            PreviewTimerService.STOP, PreviewTimerService.START_FLOW, PreviewTimerService.PAUSE, PreviewTimerService.RESTART,
            PreviewTimerService.RESET_SESSION, PreviewTimerService.RESET_LIMITS, PreviewTimerService.RESET_COUNTERS, PreviewTimerService.APPLY_FLOW_ORDER, PreviewTimerService.SHUFFLE_FLOW, PreviewTimerService.REVERSE_FLOW, PreviewTimerService.START_AD_HOC_BREAK,
            PreviewTimerService.EXTEND, PreviewTimerService.REDUCE, PreviewTimerService.UNDO_DURATION, PreviewTimerService.RESET_DURATION, PreviewTimerService.UNDO_ACTION,
            PreviewTimerService.FINISH_BREAK, PreviewTimerService.POSTPONE_TRANSITION -> false
            PreviewTimerService.SKIP, PreviewTimerService.POSTPONE -> mode == "semi-strict" && activeBreak
            PreviewTimerService.START_PENDING -> mode == "semi-strict"
            else -> true
        }
    }
}
