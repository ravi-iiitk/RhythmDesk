package app.rhythmdesk.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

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
}
