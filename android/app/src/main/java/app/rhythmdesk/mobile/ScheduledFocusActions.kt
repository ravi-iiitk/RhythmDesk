package app.rhythmdesk.mobile

/** Focus stays active while allowing only explicitly configured break actions in semi-strict mode. */
object ScheduledFocusActions {
    fun allows(mode: String?, action: String?, activeBreak: Boolean): Boolean {
        if (mode == null) return true
        return when (action) {
            PreviewTimerService.STOP, PreviewTimerService.START_FLOW, PreviewTimerService.PAUSE, PreviewTimerService.RESTART,
            PreviewTimerService.RESET_SESSION, PreviewTimerService.RESET_LIMITS,
            PreviewTimerService.EXTEND, PreviewTimerService.REDUCE,
            PreviewTimerService.FINISH_BREAK, PreviewTimerService.POSTPONE_TRANSITION -> false
            PreviewTimerService.SKIP, PreviewTimerService.POSTPONE -> mode == "semi-strict" && activeBreak
            else -> true
        }
    }
}
