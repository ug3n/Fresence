package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertEquals

class ScriptShiftTest {
    @Test
    fun aMoodChangingMidMorphDoesNotJump() {
        val shift = ScriptShift("working")
        shift.aim("waiting")

        shift.aim("done")
        assertEquals("working" to "waiting", shift.from to shift.to)

        shift.land()
        shift.aim("done")
        assertEquals("waiting" to "done", shift.from to shift.to)
    }
}
