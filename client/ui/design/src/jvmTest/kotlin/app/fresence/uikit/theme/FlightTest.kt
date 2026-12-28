package app.fresence.uikit.theme

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FlightTest {
    private val screen = Rect(0f, 0f, 1000f, 2000f)
    private val tile = Rect(100f, 300f, 400f, 600f)

    @Test
    fun stageFollowsTheSpringAndItsAim() {
        assertEquals(FlightStage.AtOrigin, flightStage(running = false, target = 0f) { 0f })
        assertEquals(FlightStage.Opening, flightStage(running = true, target = 1f) { 0.3f })
        assertEquals(FlightStage.Closing, flightStage(running = true, target = 0f) { 0.7f })
        assertEquals(FlightStage.OnScreen, flightStage(running = false, target = 1f) { 1f })
        assertEquals(FlightStage.OnScreen, flightStage(running = false, target = 0.4f) { 0.4f })
    }

    @Test
    fun thePictureCoversEveryFlightRectAndFitsTheScreenRectOfItsOwnAspect() {
        val content = Size(400f, 300f)
        assertEquals(1f, coverScale(content, Size(300f, 300f)))
        assertEquals(1.5f, coverScale(content, Size(600f, 450f)))
        assertEquals(350f / 400f, coverScale(content, Size(350f, 250f)))
    }

    @Test
    fun theFlightEndsAtAnOriginAtLeastHalfInSightAndInPlaceOtherwise() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction)) }
        }
        waitForIdle()
        val halfSeen = Rect(100f, 1850f, 400f, 2150f)
        val mostlyGone = Rect(100f, 1900f, 400f, 2200f)
        val full = Rect(0f, 500f, 1000f, 1250f)
        assertEquals(halfSeen, flight!!.end({ halfSeen }, full, screen).rect)
        assertEquals(1f, flight!!.end({ halfSeen }, full, screen).seen)
        val inPlace = flight!!.end({ mostlyGone }, full, screen)
        assertEquals(full.center, inPlace.rect.center)
        assertTrue(inPlace.rect.width < full.width && inPlace.rect.height < full.height)
        assertEquals(0f, inPlace.seen)
    }

    @Test
    fun aFlightWhoseOriginIsGoneLeavesBelowTheWindowAndFades() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction)) }
        }
        waitForIdle()
        val gone = flight!!.end({ null }, Rect(0f, 500f, 1000f, 1250f), screen)
        assertTrue(gone.rect.top >= screen.bottom, "${gone.rect}")
        assertEquals(0f, gone.seen)
    }

    @Test
    fun theDrawnRectFollowsAnOriginThatMovesByOneMinusP() = runComposeUiTest {
        var origin = tile
        var flight: Flight? = null
        var half: Rect? = null
        setContent {
            val scope = rememberCoroutineScope()
            val made = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction)) }.also { flight = it }
            LaunchedEffect(made) { made.follow(0.5f) }
            half = made.place({ origin }, screen)
        }
        waitForIdle()
        assertEquals(lerpOf(tile, 0.5f), half)
        origin = tile.translate(0f, 200f)
        flight!!.follow(0.5f)
        waitForIdle()
        assertEquals(lerpOf(tile.translate(0f, 200f), 0.5f), flight!!.place({ origin }, screen))
        assertEquals(100f, flight!!.place({ origin }, screen).top - half!!.top)
    }

    @Test
    fun aCloseMidOpenRetargetsFromWhereItIsAndLandsAtTheOrigin() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction)) }
        }
        waitForIdle()
        flight!!.open()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(120)
        val mid = flight!!.p
        assertTrue(mid > 0f && mid < 1f, "p=$mid")
        assertEquals(FlightStage.Opening, flight!!.stage)
        flight!!.close()
        assertEquals(FlightStage.Closing, flight!!.stage)
        mainClock.advanceTimeBy(100)
        assertTrue(flight!!.p > 0f)
        mainClock.advanceTimeBy(4000)
        assertEquals(0f, flight!!.p)
        assertEquals(FlightStage.AtOrigin, flight!!.stage)
    }

    @Test
    fun theFadeOfADraggedCloseNeitherDropsBackNorJumpsOnAReopen() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction)) }
        }
        waitForIdle()
        flight!!.open()
        mainClock.advanceTimeBy(4000)
        flight!!.pull.follow(Offset(0f, 500f))
        flight!!.close()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(100)
        assertEquals(500f, flight!!.pulledAway)
        flight!!.open()
        assertEquals(500f, flight!!.pulledAway)
        mainClock.advanceTimeBy(4000)
        assertEquals(0f, flight!!.pulledAway)
        flight!!.pull.follow(Offset(0f, 500f))
        flight!!.close()
        mainClock.advanceTimeBy(4000)
        flight!!.open()
        assertEquals(0f, flight!!.pulledAway)
    }

    @Test
    fun aReleaseWithADownwardSpeedKeepsPFallingFromTheFirstFrame() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction), Motion.flight(Motion.RestFraction)) }
        }
        waitForIdle()
        flight!!.open()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(120)
        assertEquals(FlightStage.Opening, flight!!.stage)
        flight!!.close(velocity = -1.5f)
        val seen = mutableListOf(flight!!.p)
        repeat(30) {
            mainClock.advanceTimeByFrame()
            seen += flight!!.p
        }
        assertTrue(seen.zipWithNext().all { (a, b) -> b <= a }, "p reversed: $seen")
        assertTrue(seen[2] < seen[0], "p did not fall from the first frames: $seen")
        mainClock.advanceTimeBy(4000)
        assertEquals(0f, flight!!.p)
    }

    @Test
    fun aDragReleasedDownCarriesItsPullOnAndArcsBackWithTheClose() = runComposeUiTest {
        var flight: Flight? = null
        setContent {
            val scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope, Motion.panel(Motion.RestFraction), Motion.flight(Motion.RestFraction), pulls = Motion.panel()) }
        }
        waitForIdle()
        flight!!.open()
        mainClock.advanceTimeBy(4000)
        flight!!.pull.follow(Offset(0f, 100f))
        mainClock.advanceTimeByFrame()
        flight!!.close(pullSpeed = Offset(0f, 900f))
        val pulls = mutableListOf(flight!!.pull.value.y)
        val landedEarly = mutableListOf<Float>()
        repeat(60) {
            mainClock.advanceTimeByFrame()
            pulls += flight!!.pull.value.y
            if (flight!!.pull.value.y != 0f && flight!!.stage != FlightStage.Closing) landedEarly += flight!!.pull.value.y
        }
        assertTrue(pulls[1] > pulls[0], "the pull stopped or reversed on release: $pulls")
        assertTrue(pulls.last() < 1f, "the pull did not come back: $pulls")
        assertEquals(emptyList(), landedEarly, "the flight left Closing while its pull still moved")
        mainClock.advanceTimeBy(4000)
        assertEquals(0f, flight!!.pull.value.y)
        assertEquals(FlightStage.AtOrigin, flight!!.stage)
    }

    @Test
    fun aDraggedCloseLandsWithinAFrameOfThePhotoSeatingInItsTile() = runComposeUiTest {
        var flight: Flight? = null
        var scope: CoroutineScope? = null
        setContent {
            scope = rememberCoroutineScope()
            flight = remember(scope) { Flight(scope!!, Motion.panel(Motion.RestFraction), Motion.flight(Motion.RestFraction), pulls = Motion.panel()) }
        }
        waitForIdle()
        flight!!.open()
        mainClock.advanceTimeBy(4000)
        flight!!.pull.follow(Offset(0f, 300f))
        mainClock.advanceTimeByFrame()
        flight!!.close(pullSpeed = Offset(0f, 900f))
        var landed = false
        scope!!.launch { flight!!.landed { landed = true } }
        val drawn = mutableListOf<Rect>()
        var landedFrame: Int? = null
        repeat(LANDING_FRAMES) { frame ->
            mainClock.advanceTimeByFrame()
            drawn += flight!!.place({ tile }, screen)
            if (landed && landedFrame == null) landedFrame = frame
        }
        val seatedFrame = drawn.indices.first { i -> drawn.drop(i).all { it.within(tile, SEATED_PX) } }
        val at = checkNotNull(landedFrame) { "the close never landed in $LANDING_FRAMES frames, drawn ${drawn.takeLast(5)}" }
        val around = drawn.drop(min(at, seatedFrame)).take(4)
        assertTrue(abs(at - seatedFrame) <= 1, "Landed at frame $at, the photo seated within $SEATED_PX px at frame $seatedFrame; drawn $around")
    }

    private fun Rect.within(other: Rect, px: Float) =
        abs(left - other.left) <= px && abs(top - other.top) <= px && abs(right - other.right) <= px && abs(bottom - other.bottom) <= px

    private fun lerpOf(from: Rect, t: Float) = androidx.compose.ui.geometry.lerp(from, screen, t)

    private companion object {
        const val LANDING_FRAMES = 120
        const val SEATED_PX = 0.5f
    }
}
