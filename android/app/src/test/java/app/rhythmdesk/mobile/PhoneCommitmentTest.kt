package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneCommitmentTest {
    @Test fun validCommitmentIsActiveOnlyDuringItsOwnWindow() {
        val value = PhoneCommitment("id", PhoneCommitmentReason.INTERVIEW, 100, 200)
        assertFalse(value.active(99))
        assertTrue(value.active(100))
        assertTrue(value.active(199))
        assertFalse(value.active(200))
        assertEquals(listOf(value), PhoneCommitmentCodec.decode(PhoneCommitmentCodec.encode(listOf(value))))
    }
    @Test fun rejectsInvalidOrDuplicateCommitments() {
        assertThrows(IllegalArgumentException::class.java) { PhoneCommitment("id", PhoneCommitmentReason.CALL, 100, 100) }
        val value = PhoneCommitment("id", PhoneCommitmentReason.CALL, 100, 200)
        assertThrows(IllegalArgumentException::class.java) { PhoneCommitmentCodec.encode(listOf(value, value)) }
    }
}
