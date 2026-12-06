package app.rhythmdesk.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalTime

class ScheduledFocusWindowsTest {
    private val snapshot = JSONObject("""{"schedules":[{"id":"work","enabled":true,"focusSessions":[{"id":"study","name":"Study","startTime":"10:00","endTime":"11:00","daysOfWeek":[1],"enabled":true,"mode":"strict"}]}]}""")
    private val now = Instant.parse("2026-12-07T10:30:00Z").toEpochMilli()
    @Test fun activeOnlyForItsPhoneScheduleAndTime() {
        assertNull(ScheduledFocusWindows.active(snapshot, "laptop:other", now, ZoneOffset.UTC))
        assertNull(ScheduledFocusWindows.active(snapshot, "laptop:work", now - 31 * 60_000, ZoneOffset.UTC))
        val active = ScheduledFocusWindows.active(snapshot, "laptop:work", now, ZoneOffset.UTC)!!
        assertEquals("strict", active.mode)
        assertEquals("Study", active.window.rule.name)
        assertNull(ScheduledFocusWindows.active(snapshot, "laptop:work", now, ZoneOffset.UTC, mapOf(active.window.key to active.window.end)))
    }
    @Test fun focusRulesKeepStrictControlsAndPermitOnlyConfiguredBreakActionsInSemiStrict() {
        val skip = PreviewTimerService.SKIP
        val postpone = PreviewTimerService.POSTPONE
        assertFalse(ScheduledFocusActions.allows("strict", skip, true))
        assertFalse(ScheduledFocusActions.allows("strict", postpone, true))
        assertTrue(ScheduledFocusActions.allows("semi-strict", skip, true))
        assertTrue(ScheduledFocusActions.allows("semi-strict", postpone, true))
        assertFalse(ScheduledFocusActions.allows("semi-strict", skip, false))
        assertFalse(ScheduledFocusActions.allows("semi-strict", PreviewTimerService.PAUSE, true))
        assertTrue(ScheduledFocusActions.allows(null, skip, true))
    }
    @Test fun manualFocusStaysStrictWhenScheduledFocusOverlaps() {
        assertEquals("strict", ScheduledFocusActions.effectiveMode(true, "semi-strict"))
        assertEquals("strict", ScheduledFocusActions.effectiveMode(true, null))
        assertEquals("semi-strict", ScheduledFocusActions.effectiveMode(false, "semi-strict"))
        assertNull(ScheduledFocusActions.effectiveMode(false, null))
        val mode = ScheduledFocusActions.effectiveMode(true, "semi-strict")
        assertFalse(ScheduledFocusActions.allows(mode, PreviewTimerService.SKIP, true))
        assertFalse(ScheduledFocusActions.allows(mode, PreviewTimerService.POSTPONE, true))
        assertFalse(ScheduledFocusActions.allows(mode, PreviewTimerService.PAUSE, false))
    }
    @Test fun semiStrictManualFocusCannotWeakenOverlappingStrictFocus() {
        assertEquals("semi-strict", ScheduledFocusActions.effectiveMode(true, null, "semi-strict"))
        assertEquals("semi-strict", ScheduledFocusActions.effectiveMode(true, "semi-strict", "semi-strict"))
        assertEquals("strict", ScheduledFocusActions.effectiveMode(true, "strict", "semi-strict"))
        assertEquals("strict", ScheduledFocusActions.effectiveMode(true, null, "unknown"))
        assertTrue(ScheduledFocusActions.allows("semi-strict", PreviewTimerService.SKIP, true))
        assertFalse(ScheduledFocusActions.allows("semi-strict", PreviewTimerService.SKIP, false))
        assertFalse(ScheduledFocusActions.allows("strict", PreviewTimerService.SKIP, true))
    }
    @Test fun phoneFocusSurvivesScheduleStorageAndDismissesOnlyCurrentOccurrence() {
        val base = defaultSchedule("Phone", LocalTime.of(9, 0), LocalTime.of(17, 0), setOf(1))
        val schedule = base.copy(focusSessions = listOf(DisciplineRule("focus", "Study", LocalTime.of(10, 0), LocalTime.of(11, 0), false, days = setOf(1))))
        val saved = ScheduleCodec.decode(ScheduleCodec.encode(listOf(schedule))).single()
        assertEquals(schedule.focusSessions, saved.focusSessions)
        val active = ScheduledFocusWindows.activePhone(saved, now, ZoneOffset.UTC)!!
        assertEquals("semi-strict", active.mode)
        assertNull(ScheduledFocusWindows.activePhone(saved, now, ZoneOffset.UTC, mapOf(active.window.key to active.window.end)))
        assertNull(ScheduledFocusWindows.activePhone(saved, now - 31 * 60_000, ZoneOffset.UTC))
    }
    @Test fun nextFocusBoundaryWorksForPhoneAndLaptopSchedules() {
        val base = defaultSchedule("Phone", LocalTime.of(9, 0), LocalTime.of(17, 0), setOf(1))
        val phone = base.copy(focusSessions = listOf(DisciplineRule("focus", "Study", LocalTime.of(10, 0), LocalTime.of(11, 0), true, days = setOf(1))))
        val before = now - 60 * 60_000
        val start = now - 30 * 60_000
        assertEquals(start, ScheduledFocusWindows.nextChange(phone, null, before, ZoneOffset.UTC))
        assertEquals(now + 30 * 60_000, ScheduledFocusWindows.nextChange(phone, null, now, ZoneOffset.UTC))
        assertEquals(start, ScheduledFocusWindows.nextChange(phone.copy(id = "laptop:work"), snapshot, before, ZoneOffset.UTC))
        assertEquals(now + 30 * 60_000, ScheduledFocusWindows.nextChange(phone.copy(id = "laptop:work"), snapshot, now, ZoneOffset.UTC))
    }
}
