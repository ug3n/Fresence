package app.fresence.devcapture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EncoderPlanTest {
    @Test
    fun `a 1080 wide display at 120 hz is encoded at its own size and 120 fps`() {
        val plan = planEncoder(1080, 2400, 120) { _, _ -> 240 }
        assertEquals(EncoderPlan(1080, 2400, 120, plan.bitrate), plan)
    }

    @Test
    fun `a larger display is scaled so its short side is 1080 and the frame rate is not cut`() {
        val plan = planEncoder(1440, 3120, 120) { _, _ -> 240 }
        assertEquals(1080, plan.width)
        assertEquals(2340, plan.height)
        assertEquals(120, plan.frameRate)
    }

    @Test
    fun `when the encoder cannot do the refresh rate at that size the size shrinks before the frame rate drops`() {
        val plan = planEncoder(1440, 3120, 120) { w, _ -> if (w > 900) 60 else 120 }
        assertEquals(120, plan.frameRate)
        assertTrue(plan.width <= 900)
    }

    @Test
    fun `when no size reaches the refresh rate the frame rate falls to what the encoder can do at the smallest size`() {
        val plan = planEncoder(1080, 2400, 144) { _, _ -> 90 }
        assertEquals(90, plan.frameRate)
        assertTrue(plan.width < 700)
    }

    @Test
    fun `sides are even`() {
        val plan = planEncoder(1081, 2401, 60) { _, _ -> 240 }
        assertEquals(0, plan.width % 2)
        assertEquals(0, plan.height % 2)
    }

    @Test
    fun `bitrate grows with the frame rate`() {
        val at60 = planEncoder(1080, 2400, 60) { _, _ -> 240 }
        val at120 = planEncoder(1080, 2400, 120) { _, _ -> 240 }
        assertTrue(at120.bitrate > at60.bitrate)
    }

    @Test
    fun `bitrate stays between 8 and 48 megabits`() {
        assertEquals(8_000_000, planEncoder(720, 1280, 30) { _, _ -> 240 }.bitrate)
        assertEquals(48_000_000, planEncoder(1080, 2400, 240) { _, _ -> 480 }.bitrate)
    }
}
