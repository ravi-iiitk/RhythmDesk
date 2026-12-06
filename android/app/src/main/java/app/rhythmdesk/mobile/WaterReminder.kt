package app.rhythmdesk.mobile

/** A reminder is due only while the phone schedule is running and no rest hold is active. */
object WaterReminder {
    fun due(enabled: Boolean, intervalMinutes: Int, lastAt: Long, now: Long, available: Boolean): Boolean =
        enabled && available && intervalMinutes in 5..60 && lastAt > 0 && now >= lastAt && now - lastAt >= intervalMinutes * 60_000L
    fun overlayAllowed(screenOn: Boolean, important: Boolean, focus: Boolean, protected: Boolean, inBreak: Boolean, inRest: Boolean, inCall: Boolean = false): Boolean =
        screenOn && !important && !focus && !protected && !inBreak && !inRest && !inCall
}
