package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class BreakPolicyTest {
    private val options = BreakOptions(true, true, true, 2, true, 1, setOf(5, 10))
    @Test fun strictDoesNotOverrideSeparateSkipAndPostponeSettings() {
        val actions = BreakPolicy.actions(options, BreakUsage())
        assertFalse(actions.canDismissEarly); assertTrue(actions.canSkip); assertEquals(setOf(2, 5, 10), actions.postponeMinutes)
    }
    @Test fun limitsAndDisabledSettingsAreEnforcedIndependently() {
        val actions = BreakPolicy.actions(options, BreakUsage(skipsToday = 2, postponesToday = 1))
        assertFalse(actions.canSkip); assertTrue(actions.postponeMinutes.isEmpty())
        val disabled = BreakPolicy.actions(options.copy(enabled = false), BreakUsage())
        assertFalse(disabled.canDismissEarly); assertFalse(disabled.canSkip); assertTrue(disabled.postponeMinutes.isEmpty())
    }
}
