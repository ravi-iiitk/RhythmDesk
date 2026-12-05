package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class SessionPolicyTest {
    @Test fun eventAccessTemporarilyReleasesButDoesNotMoveFocusEnd() {
        val focus = ProtectedSession("focus", SessionKind.FOCUS, 0, 100, true)
        val access = listOf(AccessWindow(20, 40, setOf("meeting")))
        assertTrue(SessionPolicy.decide(listOf(focus), access, 19).shouldBlock)
        val during = SessionPolicy.decide(listOf(focus), access, 20)
        assertFalse(during.shouldBlock); assertTrue(during.shouldPauseWork); assertEquals(100, during.activeSession!!.endsAt)
        assertTrue(SessionPolicy.decide(listOf(focus), access, 40).shouldBlock)
        assertFalse(SessionPolicy.decide(listOf(focus), access, 100).shouldBlock)
    }
    @Test fun disciplineHoldsWorkAndWinsOverlap() {
        val focus = ProtectedSession("f", SessionKind.FOCUS, 0, 100, true)
        val discipline = ProtectedSession("d", SessionKind.DISCIPLINE, 10, 80, true)
        val decision = SessionPolicy.decide(listOf(focus, discipline), emptyList(), 20)
        assertEquals(SessionKind.DISCIPLINE, decision.activeSession!!.kind); assertTrue(decision.shouldPauseWork)
    }
    @Test fun restartingOrPausingActivityDoesNotChangeFocusDeadline() {
        val focus = ProtectedSession("focus", SessionKind.FOCUS, 0, 5000, true)
        val running = FlowTimer.start(listOf(FlowStep("Sit", 3000), FlowStep("Stand", 2000)), 0)
        val restarted = FlowTimer.restart(running, 2000)
        val paused = FlowTimer.pause(restarted, 3000)
        assertEquals(2000, paused.remainingMs)
        assertTrue(SessionPolicy.decide(listOf(focus), emptyList(), 4999).shouldBlock)
        assertFalse(SessionPolicy.decide(listOf(focus), emptyList(), 5000).shouldBlock)
    }
    @Test fun accessIsIndependentFromWhetherAProtectedSessionExists() {
        val decision = SessionPolicy.decide(emptyList(), listOf(AccessWindow(5, 10, setOf("planned"))), 6)
        assertNull(decision.activeSession); assertTrue(decision.shouldPauseWork); assertFalse(decision.shouldBlock)
    }
}
