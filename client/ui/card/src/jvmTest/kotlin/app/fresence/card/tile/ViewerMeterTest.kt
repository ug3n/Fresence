package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.card.media.METER_FRAME_STEP
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 8L
private const val FRAMES = 250
private const val LAG = 0.05f
private const val CLIP_MS = 3000f
private const val CATCH_UP_MS = 320L
private const val WAVE_FRAMES = 50
private const val FLATTENING_FRAMES = 12
private const val STILL_WAVE_MS = 500L
private const val METER = "meter"

@OptIn(ExperimentalTestApi::class)
class ViewerMeterTest {
    @Test
    fun theViewerMeterKeepsUpWithAClipReportingEveryFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        val played = mutableFloatStateOf(0f)
        lateinit var fill: State<Float>
        setContent { fill = animatedFill({ played.floatValue }, METER_FRAME_STEP) }
        repeat(FRAMES) {
            played.floatValue = (it + 1f) / FRAMES
            mainClock.advanceTimeBy(FRAME_MS)
        }
        waitForIdle()
        assertTrue(played.floatValue - fill.value < LAG, "the meter shows ${fill.value} of a clip played to ${played.floatValue}")
    }

    @Test
    fun aReplayedClipsMeterRunsBackToTheStartInsteadOfMeetingPlaybackMidway() = runComposeUiTest {
        mainClock.autoAdvance = false
        val played = mutableFloatStateOf(1f)
        lateinit var fill: State<Float>
        setContent { fill = animatedFill({ played.floatValue }, METER_FRAME_STEP) }
        mainClock.advanceTimeBy(FRAME_MS)
        var elapsed = 0L
        var lowest = 1f
        val path = mutableListOf<Float>()
        while (elapsed < CATCH_UP_MS) {
            played.floatValue = elapsed / CLIP_MS
            mainClock.advanceTimeBy(FRAME_MS)
            elapsed += FRAME_MS
            lowest = minOf(lowest, fill.value)
            path += fill.value
        }
        assertTrue(path.first() > 0.5f, "the replayed meter cut to the start in one frame instead of easing there: $path")
        assertTrue(lowest < LAG, "the replayed meter turned back at $lowest instead of the start")
        assertTrue(abs(fill.value - played.floatValue) < 0.01f, "$CATCH_UP_MS ms after the replay the meter shows ${fill.value} at ${played.floatValue}")
    }

    @Test
    fun aMeterDraggedByTheFingerFollowsItOnEveryFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        val dragged = mutableFloatStateOf(1f)
        lateinit var fill: State<Float>
        setContent { fill = animatedFill({ dragged.floatValue }, METER_FRAME_STEP, follows = { true }) }
        mainClock.advanceTimeBy(FRAME_MS)
        val lags = (1..30).map { frame ->
            dragged.floatValue = 1f - frame / 30f
            mainClock.advanceTimeBy(FRAME_MS)
            abs(fill.value - dragged.floatValue)
        }
        assertTrue(lags.all { it < 0.001f }, "the meter trails the finger by ${lags.max()}")
    }

    @Test
    fun aPlayingClipsWaveStandsStillInsteadOfTravellingAlongTheMeter() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { Box(Modifier.size(300.dp, 24.dp).testTag(METER)) { ClipMeter({ 0.5f }, wavy = true, Modifier.size(300.dp, 24.dp), Color.White) } }
        mainClock.advanceTimeBy(1000)
        val before = onNodeWithTag(METER).captureToImage().toPixelMap()
        mainClock.advanceTimeBy(STILL_WAVE_MS)
        val after = onNodeWithTag(METER).captureToImage().toPixelMap()
        val moved = (0 until before.width).sumOf { x -> (0 until before.height).count { y -> before[x, y] != after[x, y] } }
        assertEquals(0, moved, "$moved pixels of a playing clip's meter changed while its position stood")
    }

    @Test
    fun aClipThatEndsFlattensItsWaveInsteadOfDroppingItInOneFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        var playing by mutableStateOf(true)
        var played by mutableFloatStateOf(0.9f)
        setContent { Box(Modifier.size(300.dp, 24.dp)) { ClipMeter({ played }, wavy = playing, Modifier.size(300.dp, 24.dp), Color.White, METER_FRAME_STEP) } }
        mainClock.advanceTimeBy(1000)
        val trace = traceFrames(WAVE_FRAMES, pixels = true) {
            if (it == 0) {
                played = 1f
                playing = false
            }
        }
        val (width, height) = trace.size
        val wave = Rect(0f, 0f, width * 0.85f, height.toFloat())
        trace.assertNoHold("ended clip wave", wave, within = FLATTENING_FRAMES)
        trace.assertNoPop("ended clip wave", wave)
    }
}
