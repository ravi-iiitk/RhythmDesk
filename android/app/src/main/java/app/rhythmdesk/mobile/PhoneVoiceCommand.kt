package app.rhythmdesk.mobile

import java.util.Locale

internal data class PhoneVoiceCommand(val action: String, val minutes: Int = 0, val name: String? = null)

/** Explicit phrases only: recognition never overrides the timer's protection rules. */
internal object PhoneVoiceParser {
    const val QUERY = "voice:query"
    const val SETTINGS = "voice:settings"
    const val FOCUS = "voice:focus"
    fun parse(input: String): PhoneVoiceCommand? {
        var text = input.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ").replace(Regex("[.!?]+$"), "")
        text = text.replace(Regex("\\bhalf (?:an? )?hour\\b"), "30 minutes").replace(Regex("\\b(?:an?|one) hour\\b"), "60 minutes")
        text = text.replace(Regex("\\btwenty[- ]five\\b"), "25").replace(Regex("\\bforty[- ]five\\b"), "45")
        val words = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30, "sixty" to 60)
        text = text.replace(Regex("\\b(${words.keys.joinToString("|")})\\b")) { words.getValue(it.value).toString() }
        val simple = when (text) {
            "pause", "pause timer", "pause the timer", "hold", "freeze" -> PreviewTimerService.PAUSE
            "resume", "resume timer", "continue", "unpause", "carry on" -> PreviewTimerService.RESUME
            "skip", "skip activity", "skip break", "skip this", "next phase", "move on" -> PreviewTimerService.SKIP
            "restart", "restart activity", "restart this", "redo" -> PreviewTimerService.RESTART
            "start next", "start next activity", "next activity", "begin next" -> PreviewTimerService.START_NEXT
            "take postponed break", "start pending break", "take pending break", "take the pending break", "take break now" -> PreviewTimerService.START_PENDING
            "undo" -> PreviewTimerService.UNDO_ACTION
            "reset duration", "reset time", "undo extend", "undo reduce", "original duration" -> PreviewTimerService.RESET_DURATION
            "reset session", "reset", "start over", "fresh start" -> PreviewTimerService.RESET_SESSION
            "reset counters", "reset counters and limits", "clear counters", "reset stats" -> PreviewTimerService.RESET_COUNTERS
            "shuffle", "shuffle flow", "shuffle the flow", "randomize" -> PreviewTimerService.SHUFFLE_FLOW
            "reverse", "reverse flow", "reverse the flow" -> PreviewTimerService.REVERSE_FLOW
            "end rest", "stop rest", "end break", "stop break", "cancel rest" -> PreviewTimerService.FINISH_REST
            "status", "what is happening", "what's happening", "what phase", "current phase", "time left", "how much time", "remaining", "how long" -> QUERY
            "open settings", "go to settings", "show settings" -> SETTINGS
            else -> null
        }
        if (simple != null) return PhoneVoiceCommand(simple)
        val rest = Regex("^(?:start |take |begin |i need )?(bio break|bathroom break|quick rest|lunch break|dinner(?: break)?|rest)(?: for (\\d{1,3})(?: minutes?| mins?)?)?$").matchEntire(text)
        if (rest != null) {
            val label = when (rest.groupValues[1]) { "bio break", "bathroom break" -> "Bio Break"; "lunch break" -> "Lunch Break"; "dinner", "dinner break" -> "Dinner"; "quick rest" -> "Quick Rest"; else -> "Rest" }
            val minutes = rest.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: when (label) { "Bio Break" -> 2; "Lunch Break" -> 60; "Dinner" -> 30; "Quick Rest" -> 5; else -> 15 }
            return if (minutes in 1..720) PhoneVoiceCommand(PreviewTimerService.START_REST, minutes, label) else null
        }
        val focus = Regex("^(?:start |begin |enable )?(?:focus|focus mode|deep work)(?: for (\\d{1,3})(?: minutes?| mins?)?)?$").matchEntire(text)
        if (focus != null) { val minutes = focus.groupValues[1].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 60; return if (minutes in 1..240) PhoneVoiceCommand(FOCUS, minutes) else null }
        val timedPause = Regex("^pause (?:for |the next )(\\d{1,3})(?: minutes?| mins?)?$").matchEntire(text)
        if (timedPause != null) { val minutes = timedPause.groupValues[1].toInt(); return if (minutes in 1..720) PhoneVoiceCommand(PreviewTimerService.START_REST, minutes, "Timed pause") else null }
        if (text in setOf("take a break", "break", "i need a break")) return PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, 5)
        if (text in setOf("extend", "more time")) return PhoneVoiceCommand(PreviewTimerService.EXTEND, 2)
        if (text in setOf("reduce", "shorten", "prepone")) return PhoneVoiceCommand(PreviewTimerService.REDUCE, 1)
        if (text in setOf("postpone", "delay break")) return PhoneVoiceCommand(PreviewTimerService.POSTPONE, 5)
        val breakDuration = Regex("^(?:break for (\\d{1,2}) minutes?|(\\d{1,2}) minute break)$").matchEntire(text)
        if (breakDuration != null) {
            val minutes = (breakDuration.groupValues[1].ifEmpty { breakDuration.groupValues[2] }).toInt()
            return if (minutes in 1..60) PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, minutes) else null
        }
        val match = Regex("^(extend|add|reduce|shorten|postpone|delay|take a break|take) (?:by |for )?(\\d{1,2})(?: minutes?| mins?)?$").matchEntire(text) ?: return null
        val minutes = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..60 } ?: return null
        val action = when (match.groupValues[1]) { "extend", "add" -> PreviewTimerService.EXTEND; "reduce", "shorten" -> PreviewTimerService.REDUCE; "postpone", "delay" -> PreviewTimerService.POSTPONE; else -> PreviewTimerService.START_AD_HOC_BREAK }
        return PhoneVoiceCommand(action, minutes)
    }
}

/** A recognized command must not silently act on a different schedule or phase. */
internal data class PhoneVoiceTarget(val scheduleId: String, val index: Int, val deadline: Long?, val breakKind: BreakKind?, val breakDeadline: Long?, val restEnd: Long?) {
    companion object {
        fun from(state: PhoneFlowState?): PhoneVoiceTarget? = state?.let {
            PhoneVoiceTarget(it.schedule.id, it.index, it.deadlineMs, it.periodic.active, it.periodic.endAt, it.manualRest?.endAt)
        }
    }
}
