package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class BreakSchedulingTest {
    private val short = BreakRule(true, 28)
    private val long = BreakRule(true, 90)
    private val mega = BreakRule(true, 180)
    @Test fun higherPriorityDueBreakWins() {
        assertEquals(BreakKind.MEGA, BreakScheduling.due(BreakProgressState(180), short, long, mega, 5, false, true))
        assertNull(BreakScheduling.due(BreakProgressState(180), short, long, mega, 5, false, false))
    }
    @Test fun recentBreakDefersDueBreakUntilMinimumGap() {
        val progress = BreakProgressState(180, lastShortMs = 178)
        assertNull(BreakScheduling.due(progress, short, long, mega, 5, false, true))
        assertEquals(BreakKind.MEGA, BreakScheduling.due(progress.copy(workMs = 183), short, long, mega, 5, false, true))
    }
    @Test fun megaResetsLongCountdownAndFlowShortIsNotThresholdDriven() {
        val after = BreakProgressState(180).completed(BreakKind.MEGA)
        assertEquals(180, after.lastLongMs)
        assertEquals(180, after.lastShortMs)
        assertNull(BreakScheduling.due(after.copy(workMs = 210), short, long, mega, 0, true, true))
    }
    @Test fun pendingAndActiveBreaksDoNotStack() {
        assertEquals(ConflictAction.REPLACE, BreakScheduling.conflict(null, BreakKind.SHORT, BreakKind.MEGA))
        assertEquals(ConflictAction.SKIP, BreakScheduling.conflict(null, BreakKind.MEGA, BreakKind.LONG))
        assertEquals(ConflictAction.MERGE, BreakScheduling.conflict(null, BreakKind.LONG, BreakKind.LONG))
        assertEquals(ConflictAction.SKIP, BreakScheduling.conflict(BreakKind.SHORT, null, BreakKind.MEGA))
    }
}
