package app.fresence.card.tile

import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntRect
import app.fresence.ui.editor.height
import app.fresence.uikit.theme.Motion
import kotlin.math.E
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaFlightChecksTest : MediaFlickerRig() {
    private val from = IntRect(40, 300, 140, 400)
    private val to = IntRect(0, 0, 360, 640)
    private val flight = Motion.flight<Float>()
    private val panel = Motion.panel<Float>()

    private fun framesAt(shares: List<Float>) = shares.map { share ->
        fun lerp(a: Int, b: Int) = (a + (b - a) * share).roundToInt()
        val frame = IntRect(lerp(from.left, to.left), lerp(from.top, to.top), lerp(from.right, to.right), lerp(from.bottom, to.bottom))
        val side = minOf(frame.width, frame.height)
        FramedMedia(frame, IntRect(frame.center.x - side / 2, frame.center.y - side / 2, frame.center.x - side / 2 + side, frame.center.y - side / 2 + side))
    }

    private fun smooth(spring: SpringSpec<Float>) = List(SERIES_FRAMES) { springShare(spring, it) }

    private fun criticallyDampedAfterOneFrame(stiffness: Float): Float {
        val omega = sqrt(stiffness)
        val t = FRAME_MS / 1000f * omega
        return 1f - (1f + t) * E.toFloat().pow(-t)
    }

    @Test
    fun theFirstFrameLimitIsTheClosedFormShareOfTheSpringTheFlightRuns() {
        assertEquals(criticallyDampedAfterOneFrame(800f), firstFrameShare(flight), 0.0005f)
        assertEquals(criticallyDampedAfterOneFrame(400f), firstFrameShare(panel), 0.0005f)
        assertEquals(0.076f, firstFrameShare(flight), 0.001f)
        assertEquals(0.0415f, firstFrameShare(panel), 0.001f)
    }

    @Test
    fun aSmoothCriticallyDampedFlightIsGreenOnItsOwnSpring() {
        assertEquals(emptyList(), framesAt(smooth(flight)).flightFaults("close", flight))
        assertEquals(emptyList(), framesAt(smooth(panel)).flightFaults("open", panel))
    }

    @Test
    fun aTakeOffJumpOverTheSpringsShareIsRed() {
        val jump = framesAt(listOf(0f, 0.125f) + smooth(flight).drop(2))
        val faults = jump.flightFaults("close", flight)
        assertEquals(1, faults.size, "$faults")
        assertTrue("on take-off" in faults.single(), faults.single())
    }

    @Test
    fun theSameStepIsGreenOnTheFasterSpringAndRedOnTheSlowerOne() {
        val step = 0.07f
        assertEquals(emptyList(), framesAt(listOf(0f, step) + smooth(flight).drop(2)).flightFaults("close", flight))
        val onPanel = framesAt(listOf(0f, step) + smooth(panel).drop(3)).flightFaults("open", panel)
        assertTrue(onPanel.any { "on take-off" in it }, "$onPanel")
    }

    @Test
    fun aBackwardWobbleOnTheFirstFrameIsItsOwnFaultAndNotTheTakeOffStep() {
        val wobble = framesAt(listOf(0f, -0.007f, 0.125f) + smooth(flight).drop(3))
        val faults = wobble.flightFaults("close", flight)
        assertTrue(faults.any { "went back" in it }, "$faults")
        assertTrue(faults.any { "on take-off" in it }, "the first step after the wobble is still judged: $faults")
    }

    @Test
    fun aBackwardStepLaterInTheFlightIsRed() {
        val shares = smooth(flight).toMutableList().also { it[10] = it[9] - 0.02f }
        val faults = framesAt(shares).flightFaults("close", flight)
        assertTrue(faults.any { "went back" in it && "frame 10" in it }, "$faults")
    }

    private fun backwardBy(pixels: Int, spring: SpringSpec<Float>): List<String> {
        val shares = smooth(spring).toMutableList().also { it[10] = it[9] - pixels / LONGEST_TRAVEL_PX }
        return framesAt(shares).flightFaults("close", spring).filter { "went back" in it }
    }

    @Test
    fun aBackwardStepOfOnePixelIsTheMeasurementQuantumAndGreen() {
        assertEquals(emptyList(), backwardBy(1, flight))
        assertEquals(emptyList(), backwardBy(1, panel))
    }

    @Test
    fun aBackwardStepOfTwoPixelsIsRed() {
        assertEquals(1, backwardBy(2, flight).size)
        assertEquals(1, backwardBy(2, panel).size)
    }

    @Test
    fun aBackwardStepOverStillShareOnALongTravelIsRed() {
        val shares = smooth(flight).toMutableList().also { it[10] = it[9] - 0.003f }
        val frames = shares.map { share ->
            val edge = (100 + 900 * share).roundToInt()
            FramedMedia(IntRect(0, 0, edge, edge), IntRect(0, 0, edge, edge))
        }
        assertTrue(frames.flightFaults("close", flight).any { "went back" in it })
    }

    private fun photoMap(width: Int, radius: Float, backdrop: (Canvas) -> Unit = { it.fill(Color.Black) }): PixelMap {
        val image = ImageBitmap(MAP_SIDE, MAP_SIDE)
        val canvas = Canvas(image)
        backdrop(canvas)
        val left = 80f
        val top = 80f
        canvas.drawRoundRect(left, top, left + width, top + width, radius, radius, Paint().apply { color = PhotoColors[0] })
        return image.toPixelMap()
    }

    private fun Canvas.fill(color: Color) = drawRect(0f, 0f, MAP_SIDE.toFloat(), MAP_SIDE.toFloat(), Paint().apply { this.color = color })

    private fun Canvas.fillRight(from: Float, color: Color) = drawRect(from, 0f, MAP_SIDE.toFloat(), MAP_SIDE.toFloat(), Paint().apply { this.color = color })

    private fun mixedBackdrop(greyFrom: Float): (Canvas) -> Unit = {
        it.fill(Color.Black)
        it.fillRight(greyFrom, GREY)
    }

    private fun flightOver(radii: List<Float>, backdrop: (Canvas) -> Unit = { it.fill(Color.Black) }) =
        radii.mapIndexed { at, radius -> photoMap(width = 200 - at * 10, radius = radius, backdrop = backdrop).mediaCorner(CORNER_BOX_PX) }

    @Test
    fun aRoundedCornerIsMeasuredOverAUniformBackdrop() {
        for (radius in listOf(0f, 12f, 28f)) {
            val corner = assertNotNull(photoMap(width = 200, radius = radius).mediaCorner(CORNER_BOX_PX), "no corner at radius $radius")
            assertEquals(radius, corner.radius, CORNER_SLACK_PX, "radius $radius measured as $corner")
        }
    }

    @Test
    fun aSmoothCornerRoundingOverAUniformBackdropIsGreen() {
        val flight = flightOver(listOf(0f, 4f, 8f, 12f, 16f, 20f, 24f, 28f))
        assertEquals(emptyList(), flight.cornerMoves("open", 0f, 28f), "$flight")
    }

    @Test
    fun aCornerJumpOfTenPixelsOverAUniformBackdropIsRed() {
        val flight = flightOver(listOf(0f, 4f, 8f, 12f, 22f, 26f, 28f, 28f))
        val faults = flight.cornerMoves("open", 0f, 28f)
        assertTrue(faults.any { "stepped" in it }, "$faults")
    }

    @Test
    fun aMixedBackdropGivesNoCornerInsteadOfAJump() {
        assertNull(photoMap(width = 200, radius = 12f, backdrop = mixedBackdrop(greyFrom = 130f)).mediaCorner(CORNER_BOX_PX))
        assertNull(photoMap(width = 200, radius = 28f, backdrop = mixedBackdrop(greyFrom = 131f)).mediaCorner(CORNER_BOX_PX))
    }

    @Test
    fun aFlightWhereNoFrameGivesACornerIsRed() {
        val flight = flightOver(listOf(0f, 4f, 8f, 12f), backdrop = mixedBackdrop(greyFrom = 130f))
        assertTrue(flight.all { it == null })
        val faults = flight.cornerMoves("open", 0f, 12f)
        assertTrue(faults.any { "no frame gave a corner" in it }, "$faults")
    }

    @Test
    fun aPhotoFlushWithTheWindowIsSquareAndNotAGuess() {
        val image = ImageBitmap(MAP_SIDE, MAP_SIDE)
        Canvas(image).fill(PhotoColors[0])
        assertEquals(0f, assertNotNull(image.toPixelMap().mediaCorner(CORNER_BOX_PX)).radius)
    }

    private companion object {
        const val SERIES_FRAMES = 40
        const val LONGEST_TRAVEL_PX = 300f
        const val MAP_SIDE = 320
        const val CORNER_BOX_PX = 36
        val GREY = Color(0xFF808080)
    }
}
