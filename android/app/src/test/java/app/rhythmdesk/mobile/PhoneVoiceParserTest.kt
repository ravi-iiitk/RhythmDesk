package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId

class PhoneVoiceParserTest {
    @Test fun parsesExplicitActionsAndDurations() {
        assertEquals(PhoneVoiceCommand(PreviewTimerService.PAUSE), PhoneVoiceParser.parse("Pause timer"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.EXTEND, 5), PhoneVoiceParser.parse("extend by 5 minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, 10), PhoneVoiceParser.parse("take a break for 10 minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.POSTPONE, 2), PhoneVoiceParser.parse("postpone 2 minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.RESET_COUNTERS), PhoneVoiceParser.parse("reset counters"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.REVERSE_FLOW), PhoneVoiceParser.parse("reverse flow"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.EXTEND, 5), PhoneVoiceParser.parse("extend by five minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_REST, 30, "Timed pause"), PhoneVoiceParser.parse("pause for half an hour"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_REST, 2, "Bio Break"), PhoneVoiceParser.parse("bio break"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_REST, 60, "Lunch Break"), PhoneVoiceParser.parse("lunch break"))
        assertEquals(PhoneVoiceCommand(PhoneVoiceParser.FOCUS, 30), PhoneVoiceParser.parse("start focus for thirty minutes"))
        assertEquals(PhoneVoiceCommand(PhoneVoiceParser.QUERY), PhoneVoiceParser.parse("time left"))
        assertEquals(PhoneVoiceCommand(PhoneVoiceParser.SETTINGS), PhoneVoiceParser.parse("open settings"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, 5), PhoneVoiceParser.parse("five minute break"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, 7), PhoneVoiceParser.parse("break for seven minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.EXTEND, 25), PhoneVoiceParser.parse("extend by twenty five minutes"))
    }
    @Test fun rejectsAmbiguousDestructiveAndInvalidPhrases() {
        assertNull(PhoneVoiceParser.parse("please skip and reset"))
        assertNull(PhoneVoiceParser.parse("extend 0 minutes"))
        assertNull(PhoneVoiceParser.parse("extend 61 minutes"))
        assertNull(PhoneVoiceParser.parse("stop focus"))
        assertNull(PhoneVoiceParser.parse("start focus for 999 minutes"))
        assertNull(PhoneVoiceParser.parse("pause for 0 minutes"))
    }
    @Test fun targetChangesWhenTheScheduleOrActivityChanges() {
        val schedule = defaultSchedule("Work", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet())
        val state = PhoneFlowEngine.start(schedule, 1_000, ZoneId.of("UTC"))
        val target = PhoneVoiceTarget.from(state)
        assertEquals(target, PhoneVoiceTarget.from(state.copy(remainingMs = state.remainingMs - 1)))
        assertNotEquals(target, PhoneVoiceTarget.from(state.copy(deadlineMs = state.deadlineMs!! + 1)))
        assertNotEquals(target, PhoneVoiceTarget.from(state.copy(index = (state.index + 1) % schedule.steps.size)))
        assertNull(PhoneVoiceTarget.from(null))
    }
}
