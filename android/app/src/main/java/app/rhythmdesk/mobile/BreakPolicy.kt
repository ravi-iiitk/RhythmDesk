package app.rhythmdesk.mobile

data class BreakOptions(
    val enabled: Boolean,
    val strict: Boolean,
    val allowSkip: Boolean,
    val maxSkipsPerDay: Int,
    val allowPostpone: Boolean,
    val maxPostponesPerDay: Int,
    val postponeMinutes: Set<Int>,
) {
    init { require(maxSkipsPerDay >= 0 && maxPostponesPerDay >= 0 && postponeMinutes.all { it > 0 }) }
}
data class BreakUsage(val skipsToday: Int = 0, val postponesToday: Int = 0) {
    init { require(skipsToday >= 0 && postponesToday >= 0) }
}
data class BreakActions(val canDismissEarly: Boolean, val canSkip: Boolean, val postponeMinutes: Set<Int>)

/** Strict dismissal, skip and postpone are independent desktop settings. */
object BreakPolicy {
    fun actions(options: BreakOptions, usage: BreakUsage): BreakActions = BreakActions(
        canDismissEarly = options.enabled && !options.strict,
        canSkip = options.enabled && options.allowSkip && usage.skipsToday < options.maxSkipsPerDay,
        postponeMinutes = if (options.enabled && options.allowPostpone && usage.postponesToday < options.maxPostponesPerDay) options.postponeMinutes + 2 else emptySet(),
    )
}
