package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneProtectionLogTest {
    @Test fun recordsObservedChangesOnlyOnceAndKeepsFocusAndDisciplineSeparate() {
        val tracker = PhoneProtectionLog()
        val discipline = ObservedProtection("d:1", "Sleep")
        val focus = ObservedProtection("f:1", "Study")
        assertEquals(listOf("Discipline active: Sleep", "Focus active: Study"), tracker.update(discipline, focus))
        assertTrue(tracker.update(discipline, focus).isEmpty())
        assertEquals(listOf("Focus no longer active: Study"), tracker.update(discipline, null))
        assertEquals(listOf("Discipline no longer active: Sleep"), tracker.update(null, null))
    }
}
