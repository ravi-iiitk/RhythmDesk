package app.rhythmdesk.mobile

import org.junit.Assert.*
import org.junit.Test

class PhoneFlowOrderTest {
    private fun step(id: String, kind: ActivityKind) = ActivityDefinition(id, kind, 30)
    private val sit = step("sit", ActivityKind.SIT)
    private val up = step("up", ActivityKind.SIT_TO_STAND)
    private val stand = step("stand", ActivityKind.STAND)
    private val down = step("down", ActivityKind.STAND_TO_SIT)
    private val rest = step("break", ActivityKind.SHORT_BREAK)
    private val custom = step("custom", ActivityKind.CUSTOM)
    private val flow = listOf(sit, up, stand, down, rest, custom)

    @Test fun shuffleSwitchesTheFirstPostureWithoutDroppingOtherSteps() {
        val shuffled = PhoneFlowOrder.shuffle(flow)!!
        assertEquals(listOf(stand, down, sit, up, rest, custom), shuffled)
        assertEquals(flow, PhoneFlowOrder.shuffle(shuffled))
    }
    @Test fun ambiguousShuffleRefusesInsteadOfDroppingDuplicateSteps() {
        assertNull(PhoneFlowOrder.shuffle(flow + step("sit2", ActivityKind.SIT)))
        assertNull(PhoneFlowOrder.shuffle(flow.filterNot { it == up }))
    }
    @Test fun reverseRotatesToAWorkStepAndPreservesEverything() {
        assertEquals(listOf(custom, rest, down, stand, up, sit), PhoneFlowOrder.reverse(flow))
        assertEquals(listOf(stand, up, sit, rest, down), PhoneFlowOrder.reverse(flow.dropLast(1)))
        assertNull(PhoneFlowOrder.reverse(listOf(sit)))
    }
}
