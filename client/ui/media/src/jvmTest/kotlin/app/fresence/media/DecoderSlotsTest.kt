package app.fresence.media

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecoderSlotsTest {
    @Test
    fun refusesDecoderBeyondLimitAndFreesSlotAfterwards() = runBlocking {
        val slots = DecoderSlots(1)
        var nestedRan = false
        slots.withSlot { slots.withSlot { nestedRan = true } }
        assertFalse(nestedRan)
        assertTrue(slots.withSlot { nestedRan = true } != null)
        assertEquals(true, nestedRan)
    }
}
