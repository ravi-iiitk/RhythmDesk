package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneVoiceParserTest {
    @Test fun parsesExplicitActionsAndDurations() {
        assertEquals(PhoneVoiceCommand(PreviewTimerService.PAUSE), PhoneVoiceParser.parse("Pause timer"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.EXTEND, 5), PhoneVoiceParser.parse("extend by 5 minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.START_AD_HOC_BREAK, 10), PhoneVoiceParser.parse("take a break for 10 minutes"))
        assertEquals(PhoneVoiceCommand(PreviewTimerService.POSTPONE, 2), PhoneVoiceParser.parse("postpone 2 minutes"))
    }
    @Test fun rejectsAmbiguousDestructiveAndInvalidPhrases() {
        assertNull(PhoneVoiceParser.parse("please skip and reset"))
        assertNull(PhoneVoiceParser.parse("reset counters"))
        assertNull(PhoneVoiceParser.parse("extend 0 minutes"))
        assertNull(PhoneVoiceParser.parse("extend 61 minutes"))
    }
}
