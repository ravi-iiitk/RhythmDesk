package app.rhythmdesk.mobile

/** Progress from this run only. It is not a daily total or a count of completed breaks. */
object PhoneSessionSummary {
    fun countedDuration(state: PhoneFlowState): String? {
        if (state.origin == RunOrigin.STANDALONE_REST) return null
        val minutes = (state.periodic.progress.workMs.coerceAtLeast(0) / 60_000)
        return if (minutes >= 60) "${minutes / 60} hr ${minutes % 60} min" else "$minutes min"
    }
}
