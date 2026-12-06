package app.rhythmdesk.mobile

import java.util.Locale

internal data class PhoneVoiceCommand(val action: String, val minutes: Int = 0)

/** Explicit phrases only: recognition never overrides the timer's protection rules. */
internal object PhoneVoiceParser {
    fun parse(input: String): PhoneVoiceCommand? {
        val text = input.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        val simple = when (text) {
            "pause", "pause timer" -> PreviewTimerService.PAUSE
            "resume", "resume timer" -> PreviewTimerService.RESUME
            "skip", "skip activity", "skip break" -> PreviewTimerService.SKIP
            "restart", "restart activity" -> PreviewTimerService.RESTART
            "start next", "start next activity" -> PreviewTimerService.START_NEXT
            "take postponed break", "start pending break" -> PreviewTimerService.START_PENDING
            "undo" -> PreviewTimerService.UNDO_ACTION
            "reset duration" -> PreviewTimerService.RESET_DURATION
            else -> null
        }
        if (simple != null) return PhoneVoiceCommand(simple)
        val match = Regex("^(extend|reduce|postpone|take a break) (?:by |for )?(\\d{1,2})(?: minutes?| mins?)?$").matchEntire(text) ?: return null
        val minutes = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..60 } ?: return null
        val action = when (match.groupValues[1]) { "extend" -> PreviewTimerService.EXTEND; "reduce" -> PreviewTimerService.REDUCE; "postpone" -> PreviewTimerService.POSTPONE; else -> PreviewTimerService.START_AD_HOC_BREAK }
        return PhoneVoiceCommand(action, minutes)
    }
}
