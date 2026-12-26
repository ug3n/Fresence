package app.fresence.card.media.unfold

import kotlin.test.Test
import kotlin.test.assertEquals

class WheelNotchesTest {
    private val wheel = WheelNotches()

    @Test
    fun everyNotchStepsOncePerNotchHoweverFast() {
        assertEquals(listOf(1, 1, 1, -1), listOf(1f, 1f, 1f, -1f).map(wheel::add))
        assertEquals(3, wheel.add(3f))
    }

    @Test
    fun fractionsAddUpToANotch() {
        assertEquals(listOf(0, 0, 0, 1, 0), List(5) { wheel.add(0.25f) })
    }

    @Test
    fun aReversalDropsTheLeftover() {
        wheel.add(0.75f)
        assertEquals(0, wheel.add(-0.5f))
        assertEquals(-1, wheel.add(-0.5f))
    }
}
