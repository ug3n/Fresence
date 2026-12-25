package app.fresence.card.tile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import app.fresence.ui.editor.height
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LandingVerdictTest {
    private val marker = Color(0xFFEF1165)
    private val width = 160
    private val height = 200

    private fun frame(vararg boxes: Rect, color: Color = marker): PixelMap {
        val buffer = IntArray(width * height) { Color.White.toArgb() }
        for (box in boxes) {
            for (y in box.top.toInt() until box.bottom.toInt()) {
                for (x in box.left.toInt() until box.right.toInt()) buffer[y * width + x] = color.toArgb()
            }
        }
        return PixelMap(buffer, width, height, 0, width)
    }

    private fun box(step: Int) = Rect(10f + step * 8, 10f + step * 8, 110f - step * 8, 130f - step * 8)

    private fun inked(box: Rect) = Rect(box.left + 1, box.top + 1, box.right - 1, box.bottom - 1)

    private fun flight(from: Int = 0, to: Int = 5, restAt: Rect = box(to), shift: Float = 0f) = (from..to).map { LandingShot(true, frame(box(it))) } +
        List(3) { LandingShot(false, frame(restAt.translate(shift, 0f))) }

    private fun problems(shots: List<LandingShot>, destination: Rect?, kind: LegKind = LegKind.CLOSE, tileless: Boolean = false): List<String> {
        val rest = frame(box(5))
        return landingProblems("test", kind, tileless, shots, marker, destination, landing = 2f, LandingRests(rest, rest, 1f))
    }

    @Test
    fun aPictureThatShrinksIntoItsDestinationAndStopsIsOneLanding() {
        assertEquals(emptyList(), problems(flight(), inked(box(5))))
    }

    @Test
    fun aRestFrameShiftedFromTheLastFlightFrameIsALandingJump() {
        val found = problems(flight(shift = 6f), destination = null)
        assertTrue(found.any { "landing" in it }, "$found")
    }

    @Test
    fun aPictureThatRestsAwayFromItsDestinationIsReported() {
        val found = problems(flight(), inked(box(5)).translate(20f, 0f))
        assertTrue(found.any { "instead of its destination" in it }, "$found")
    }

    @Test
    fun twoPicturesInOneFrameAreReported() {
        val shots = flight().toMutableList()
        shots[2] = LandingShot(true, frame(box(2), Rect(20f, 150f, 80f, 190f)))
        val found = problems(shots, destination = null)
        assertTrue(found.any { "two pictures on frames [2]" in it }, "$found")
    }

    @Test
    fun aFrameWithNoPictureInTheMiddleOfAFlightIsABlink() {
        val shots = flight().toMutableList()
        shots[3] = LandingShot(true, frame())
        val found = problems(shots, destination = null)
        assertTrue(found.any { "blinked" in it }, "$found")
    }

    @Test
    fun aFlightThatNeverHandsOverToRestIsReported() {
        val shots = (0..5).map { LandingShot(true, frame(box(it))) }
        val found = problems(shots, destination = null)
        assertTrue(found.any { "no flight-to-rest handover" in it }, "$found")
    }

    @Test
    fun aPictureThatVanishesIntoItsOriginLeavesNothingAtRest() {
        val shots = (0..5).map { LandingShot(true, frame(box(it))) } + List(3) { LandingShot(false, frame()) }
        assertEquals(emptyList(), problems(shots, destination = box(5), tileless = true))
    }

    @Test
    fun aPictureStillDrawnAtRestAfterAVanishingCloseIsReported() {
        val shots = (0..5).map { LandingShot(true, frame(box(it))) } + List(3) { LandingShot(false, frame(box(5))) }
        val found = problems(shots, destination = Rect(0f, 0f, 1f, 1f), tileless = true)
        assertTrue(found.any { "still drawn at rest" in it }, "$found")
    }

    @Test
    fun theMarkerIsFoundByHueAndNotByPaleOrOtherColours() {
        val own = frame(Rect(10f, 20f, 50f, 50f)).picture(marker)
        assertEquals(inked(Rect(10f, 20f, 50f, 50f)), own.bounds)
        assertEquals(1, own.blobs)
        assertNull(frame(Rect(10f, 20f, 50f, 50f), color = Color(0xFF17DC53)).picture(marker).bounds)
        assertNull(frame(Rect(10f, 20f, 50f, 50f), color = Color(0xFFF7B2CA)).picture(marker).bounds)
    }

    @Test
    fun aPictureRestrictedToARegionIgnoresInkOutsideIt() {
        val pixels = frame(Rect(10f, 20f, 50f, 50f), Rect(80f, 100f, 140f, 160f))
        val inside = pixels.picture(marker, within = Rect(0f, 0f, 70f, 70f))
        assertNotNull(inside.bounds)
        assertEquals(inked(Rect(10f, 20f, 50f, 50f)), inside.bounds)
    }

    @Test
    fun anOutlineThatMovesByNPixelsIsMeasuredAsN() {
        val a = frame(Rect(10f, 20f, 70f, 80f)).mask(marker)
        val b = frame(Rect(15f, 20f, 75f, 80f)).mask(marker)
        val (step, _) = outlineStep(a, b)
        assertEquals(5f, step, 0.01f)
        assertEquals(0f, outlineStep(a, a).first, 0.01f)
    }
}
