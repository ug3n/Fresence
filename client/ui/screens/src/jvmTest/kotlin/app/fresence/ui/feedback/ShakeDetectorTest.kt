package app.fresence.ui.feedback

import app.fresence.ui.platform.AccelerometerSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShakeDetectorTest {
    private fun recorded(name: String): List<AccelerometerSample> =
        checkNotNull(javaClass.getResource("/shake/$name.csv")).readText().lines().drop(1).filter { it.isNotBlank() }.map { line ->
            val (t, x, y, z) = line.split(',')
            AccelerometerSample(t.toLong(), x.toFloat(), y.toFloat(), z.toFloat())
        }

    private fun chargesIn(samples: List<AccelerometerSample>): List<ShakeCharge> {
        val detector = ShakeDetector()
        return samples.mapNotNull { detector.sample(it) }
    }

    private fun shakesIn(samples: List<AccelerometerSample>): Int = chargesIn(samples).count { it.shake }

    private fun shaking(fromMs: Long, toMs: Long, everyMs: Long = 20): List<AccelerometerSample> =
        (fromMs..toMs step everyMs).map { AccelerometerSample(it, 0f, 0f, if (it / 100 % 2 == 0L) 25f else -15f) }

    private fun resting(fromMs: Long, toMs: Long, everyMs: Long = 20): List<AccelerometerSample> =
        (fromMs..toMs step everyMs).map { AccelerometerSample(it, 0f, 0f, 9.8f) }

    @Test
    fun aFirstTimerShakeOpensTheReport() {
        assertTrue(shakesIn(recorded("novice")) > 0)
    }

    @Test
    fun aHardTwistingShakeOpensTheReport() {
        assertTrue(shakesIn(recorded("strong-twist")) > 0)
    }

    @Test
    fun walkingWithThePhoneInAPocketIsNoShake() {
        assertEquals(0, shakesIn(recorded("pocket")))
    }

    @Test
    fun puttingThePhoneOnATableIsNoShake() {
        assertEquals(0, shakesIn(recorded("table")))
    }

    @Test
    fun theChargeClimbsStepByStepUpToTheShake() {
        val charges = chargesIn(resting(0, 1_000) + shaking(1_020, 1_600))
        val steps = charges.map { it.step }
        assertEquals(steps.sorted().distinct(), steps)
        assertTrue(charges.last().shake)
    }

    @Test
    fun aLongShakeOpensOnceUntilTheCooldownEnds() {
        assertEquals(1, shakesIn(shaking(0, 2_500)))
        assertEquals(2, shakesIn(shaking(0, 4_000)))
    }

    @Test
    fun aSingleBumpIsNoShake() {
        assertEquals(0, shakesIn(resting(0, 500) + shaking(520, 600) + resting(620, 2_000)))
    }

    private fun cursorShakes(strokePx: Float, strokeMs: Long, strokes: Int = 6): Int {
        val detector = CursorShakeDetector(minTravel = 40f)
        var shakes = 0
        repeat(strokes) { stroke ->
            for (step in 1..10) {
                val along = strokePx * step / 10
                val x = if (stroke % 2 == 0) along else strokePx - along
                if (detector.move(x, stroke * strokeMs + step * strokeMs / 10)) shakes++
            }
        }
        return shakes
    }

    @Test
    fun aQuickCursorWiggleOpensTheReportOnce() {
        assertEquals(1, cursorShakes(strokePx = 120f, strokeMs = 90))
    }

    @Test
    fun resettingForgetsTheStrokesSoFar() {
        val detector = CursorShakeDetector(minTravel = 40f)
        val xs = listOf(0f, 100f, 0f, 100f, 0f)
        xs.forEachIndexed { i, x -> detector.move(x, i * 50L) }
        detector.reset()
        assertEquals(false, detector.move(100f, 300L))
        assertEquals(false, detector.move(0f, 350L))
    }

    @Test
    fun slowSweepsAndJitterAreNotAShake() {
        assertEquals(0, cursorShakes(strokePx = 300f, strokeMs = 600))
        assertEquals(0, cursorShakes(strokePx = 20f, strokeMs = 40, strokes = 30))
    }
}
