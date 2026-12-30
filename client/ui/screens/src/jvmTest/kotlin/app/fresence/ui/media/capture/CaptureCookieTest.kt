package app.fresence.ui.media.capture

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Travel = 109.dp
private val Radius = 51.dp
private const val SPIN = 100f
private val Rolled = (109f / 51f * 180f / PI).toFloat()
private const val FRAME_NANOS = 16_000_000L
private const val FRAMES = 120
private const val PULLED_AT = 10
private const val MAX_STEP = 0.2f

class CaptureCookieTest {
    private fun place(flip: Float, discard: Float) = cookiePlace(flip, discard, SPIN, Travel, Radius)

    @Test
    fun anUnpulledCookieStaysInTheCentreAndOnlySpins() {
        assertEquals(CookiePlace(0.dp, SPIN), place(flip = 0f, discard = 0f))
    }

    @Test
    fun aPulledCookieRollsOntoTheTileAsAWheel() {
        val flipped = place(flip = 1f, discard = 0f)
        assertEquals(Travel, flipped.shift)
        assertEquals(SPIN + Rolled, flipped.turn, 0.01f)
        val binned = place(flip = 0f, discard = 1f)
        assertEquals(-Travel, binned.shift)
        assertEquals(SPIN - Rolled, binned.turn, 0.01f)
    }

    @Test
    fun aPullCaughtMidwayBackNeverLeavesTheSideTiles() {
        assertEquals(0.dp, place(flip = 0.5f, discard = 0.5f).shift)
        assertEquals(Travel, place(flip = 1.4f, discard = -0.2f).shift)
    }

    @Test
    fun theSpinUnwindsWithinOneTooth() {
        assertEquals(20f, unwound(420f), 0.01f)
    }

    @Test
    fun aHoldPulledWhileTheCookieComesBackFromTheCanDoesNotJumpIt() = runTest {
        val geometry = CaptureGeometry(DpSize(360.dp, 760.dp))
        val flip = mutableFloatStateOf(0f)
        val discard = mutableFloatStateOf(1f)
        val cookie = CookieShutter(flip, discard, recording = true, snapped = 0, thrown = 0)
        val travel = abs(cookie.place(geometry).shift.value)
        val seen = mutableListOf<Map<String, Float>>()
        val clock = BroadcastFrameClock()
        withContext(clock) {
            launch { cookie.drop(1, geometry) }
            launch { cookie.shape(recording = true, pressed = false, snaps = 0) }
            repeat(FRAMES) { frame ->
                yield()
                clock.sendFrame(frame * FRAME_NANOS)
                yield()
                if (frame == PULLED_AT) {
                    discard.floatValue = 0f
                    flip.floatValue = 1f
                }
                seen += mapOf(
                    "place" to cookie.place(geometry).shift.value / travel,
                    "shape" to cookie.cookieness,
                    "left tile" to cookie.takenLeft,
                    "right tile" to cookie.takenRight,
                )
            }
        }
        seen.zipWithNext().forEachIndexed { frame, (before, after) ->
            after.forEach { (part, value) ->
                val step = abs(value - before.getValue(part))
                assertTrue(step <= MAX_STEP, "$part jumped $step at frame $frame")
            }
        }
        assertEquals(mapOf("place" to 1f, "shape" to 1f, "left tile" to 0f, "right tile" to 1f), seen.last())
    }
}
