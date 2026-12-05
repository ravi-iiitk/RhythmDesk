package app.rhythmdesk.mobile

import java.security.SecureRandom

data class ArithmeticQuestion(val prompt: String, val answer: Int)

/** A fresh 20-question challenge must be completed in ten minutes. */
class EmergencyChallenge private constructor(val questions: List<ArithmeticQuestion>, private val startedAt: Long) {
    private var index = 0
    val currentIndex: Int get() = index
    fun expired(now: Long): Boolean = now - startedAt >= TIME_LIMIT_MS
    fun current(now: Long): ArithmeticQuestion? = if (expired(now)) null else questions.getOrNull(index)
    fun submit(answer: Int, now: Long): Boolean {
        if (expired(now) || index >= questions.size || questions[index].answer != answer) return false
        index++
        return true
    }
    fun complete(now: Long): Boolean = !expired(now) && index == QUESTION_COUNT

    companion object {
        const val QUESTION_COUNT = 20
        const val TIME_LIMIT_MS = 10 * 60_000L
        fun create(now: Long, previous: Set<String> = emptySet(), random: java.util.Random = SecureRandom()): EmergencyChallenge {
            val seen = previous.toMutableSet()
            val questions = mutableListOf<ArithmeticQuestion>()
            repeat(2000) {
                if (questions.size < QUESTION_COUNT) {
                    val a = 2 + random.nextInt(8); val b = 2 + random.nextInt(8)
                    val c = 12 + random.nextInt(24); val d = 2 + random.nextInt(4)
                    val e = 5 + random.nextInt(31); val f = 3 + random.nextInt(18)
                    val g = 2 + random.nextInt(14); val h = 2 + random.nextInt(8); val j = 2 + random.nextInt(4)
                    val prompt = when (random.nextInt(4)) {
                        0 -> "$a × $b + $c × $d + $e − $f + $g + $h × $j = ?"
                        1 -> "$e + $a × $b + $c × $d − $f + $g + $h × $j = ?"
                        2 -> "$c × $d + $e − $f + $a × $b + $g + $h × $j = ?"
                        else -> "$a × $b + $e + $c × $d + $g − $f + $h × $j = ?"
                    }
                    if (seen.add(prompt)) questions.add(ArithmeticQuestion(prompt, a*b+c*d+e-f+g+h*j))
                }
            }
            check(questions.size == QUESTION_COUNT) { "Unable to generate distinct questions" }
            return EmergencyChallenge(questions, now)
        }
    }
}
