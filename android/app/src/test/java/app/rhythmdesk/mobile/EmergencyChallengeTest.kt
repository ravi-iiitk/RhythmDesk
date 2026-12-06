package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class EmergencyChallengeTest {
    private fun evaluate(prompt: String): Int {
        val terms = prompt.removeSuffix(" = ?").replace(" − ", " + -").split(" + ")
        return terms.sumOf { term -> term.split(" × ").map(String::toInt).reduce(Int::times) }
    }
    @Test fun twentyCorrectAnswersAreRequiredWithinTimeLimit() {
        val challenge = EmergencyChallenge.create(1000, random = java.util.Random(1))
        assertEquals(20, challenge.questions.map { it.prompt }.distinct().size)
        challenge.questions.forEach { assertEquals(evaluate(it.prompt), it.answer) }
        assertFalse(challenge.submit(challenge.questions[0].answer + 1, 1001))
        assertEquals(0, challenge.currentIndex)
        challenge.questions.forEach { assertTrue(challenge.submit(it.answer, 1001)) }
        assertTrue(challenge.complete(1001))
        assertFalse(challenge.complete(1000 + EmergencyChallenge.TIME_LIMIT_MS))
    }
    @Test fun expiredChallengeCannotAcceptAnswers() {
        val challenge = EmergencyChallenge.create(0, random = java.util.Random(2))
        assertFalse(challenge.submit(challenge.questions[0].answer, EmergencyChallenge.TIME_LIMIT_MS))
        assertNull(challenge.current(EmergencyChallenge.TIME_LIMIT_MS))
    }
    @Test fun freshChallengesHaveUniqueCorrectQuestionsAcrossManySeeds() {
        for (seed in 0L until 300L) {
            val first = EmergencyChallenge.create(0, random = java.util.Random(seed))
            val seen = first.questions.map { it.prompt }.toSet()
            val next = EmergencyChallenge.create(EmergencyChallenge.TIME_LIMIT_MS, seen, java.util.Random(seed))
            assertEquals(20, next.questions.map { it.prompt }.toSet().size)
            assertTrue(next.questions.none { it.prompt in seen })
            next.questions.forEach { assertEquals(evaluate(it.prompt), it.answer) }
        }
    }
}
