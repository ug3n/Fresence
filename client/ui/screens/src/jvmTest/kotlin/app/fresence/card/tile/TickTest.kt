package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Form
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val FRAME_MS = 16L
private const val PLAY_MS = 1000L
private const val FLATTEN_WATCH_MS = 800L
private const val PAD_DP = 8
private const val WIDTH_DP = 200
private const val FILL = 0.6f
private const val EDGE_PX = 6
private const val MAX_SHIFT_PX = 1f
private const val PLAYING_SPREAD_PX = 2f
private const val FLAT_SPREAD_PX = 0.5f

@OptIn(ExperimentalTestApi::class)
class TickTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val countdown = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 4, rows = 1), form = Form.FORM_CLOCK, source = "s")
    private val state = elements { time("s", at = start + 30.seconds) }

    @Test
    fun fillSnapsOnRegularTicksAndAnimatesJumps() = runComposeUiTest {
        mainClock.autoAdvance = false
        var fraction by mutableFloatStateOf(0.5f)
        lateinit var fill: State<Float>
        setContent { fill = animatedFill({ fraction }, tickStep = 0.01f) }
        mainClock.advanceTimeByFrame()

        fraction = 0.51f
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertEquals(0.51f, fill.value, "a one-second tick lands at once")

        fraction = 0.8f
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertTrue(fill.value in 0.51f..0.79f, "a seek forward animates, got ${fill.value}")
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0.8f, fill.value)

        fraction = 0.1f
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertTrue(fill.value > 0.1f && fill.value < 0.8f, "a jump back animates, got ${fill.value}")
    }

    @Test
    fun theBarOfTheNextSongLeavesFromWhereItWasInsteadOfJumping() = runComposeUiTest {
        mainClock.autoAdvance = false
        var fraction by mutableFloatStateOf(0.6f)
        val drawn = mutableListOf<Float>()
        setContent {
            val fill = animatedFill({ fraction }, tickStep = 0.01f, holdMs = Motion.ChangeHoldMs)
            Canvas(Modifier.size(1.dp)) { drawn += fill.value }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
        fraction = 0.1f
        repeat(60) { mainClock.advanceTimeByFrame() }

        assertEquals(0.1f, drawn.last())
        val steps = drawn.zipWithNext { a, b -> abs(b - a) }
        assertTrue(steps.max() < 0.1f, "the bar moved by ${steps.max()} of its width in one frame: $drawn")
    }

    @Test
    fun hiddenGridHoldsItsTimeUntilShown() = runComposeUiTest {
        val ticker = mutableStateOf(start)
        var live by mutableStateOf(false)
        setContent {
            TileTime(ticker) {
                MaterialTheme { CardGrid(listOf(countdown).views(state), GridKind.DETAIL, null, null, live = live) }
            }
        }
        mainClock.advanceTimeBy(WARM_UP_MS)
        onNodeWithText("30").assertExists()

        ticker.value = start + 1.seconds
        waitForIdle()
        onNodeWithText("30").assertExists()

        live = true
        waitForIdle()
        onNodeWithText("29").assertExists()

        live = false
        ticker.value = start + 2.seconds
        waitForIdle()
        onNodeWithText("29").assertExists()
    }

    @Test
    fun stillPreviewShowsTilesInTheFirstFrame() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            TileTime(start) {
                MaterialTheme { CardGrid(listOf(countdown).views(state), GridKind.DETAIL, null, null, live = false) }
            }
        }
        mainClock.advanceTimeByFrame()
        onNodeWithText("30").assertExists()
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun resumingAGridKeepsTileContent() = runComposeUiTest {
        val ticker = mutableStateOf(start)
        var live by mutableStateOf(false)
        val label = tile(WidgetKind.MEASURE, Place(col = 0, row = 1, cols = 2, rows = 1), form = Form.FORM_TEXT, source = "t")
        val shown = state + elements { text("t", "Steady") }
        setContent {
            TileTime(ticker) {
                MaterialTheme { CardGrid(listOf(countdown, label).views(shown), GridKind.DETAIL, null, null, live = live) }
            }
        }
        mainClock.advanceTimeBy(WARM_UP_MS)
        val composed = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                composed += info
            }
            override fun traceEventEnd() {}
            override fun isTraceInProgress() = true
        })
        try {
            live = true
            waitForIdle()
        } finally {
            Composer.setTracer(null)
        }
        val rebuilt = composed.filter { it.startsWith("app.fresence.card.tile.ValueTile ") || it.startsWith("app.fresence.card.tile.FitText ") }
        assertEquals(emptyList(), rebuilt, "resuming a grid keeps tile content whose inputs did not change")
    }

    @Test
    fun aPausedBarFlattensItsWaveWithoutAJump() = runComposeUiTest {
        var playing by mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start) {
                MaterialTheme {
                    Box(Modifier.background(Color.Black).padding(PAD_DP.dp)) {
                        LinearMeter({ FILL }, wavy = playing, Modifier.size(WIDTH_DP.dp, 12.dp), color = Color.White)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(PLAY_MS)
        var before = centerline(onRoot().captureToImage().toPixelMap())
        assertTrue(before.spread() > PLAYING_SPREAD_PX, "the playing bar has no wave to flatten")
        runOnIdle { playing = false }
        val jumps = ArrayList<String>()
        for (t in FRAME_MS..FLATTEN_WATCH_MS step FRAME_MS) {
            mainClock.advanceTimeBy(FRAME_MS)
            val now = centerline(onRoot().captureToImage().toPixelMap())
            val shift = before.indices.maxOf { abs(now[it] - before[it]) }
            if (shift > MAX_SHIFT_PX) jumps += "the line moved $shift px at +$t ms"
            before = now
        }
        assertTrue(jumps.isEmpty(), "the wave jumped while it flattened: $jumps")
        assertTrue(before.spread() < FLAT_SPREAD_PX, "the paused bar is still wavy after $FLATTEN_WATCH_MS ms")
    }

    private fun centerline(px: PixelMap): List<Float> {
        val from = PAD_DP + EDGE_PX
        val to = PAD_DP + (WIDTH_DP * FILL).toInt() - EDGE_PX
        return (from until to).map { x ->
            var ink = 0f
            var at = 0f
            for (y in 0 until px.height) {
                val l = px[x, y].luma()
                ink += l
                at += l * y
            }
            at / ink
        }
    }

    private fun List<Float>.spread() = max() - min()

    private fun Color.luma() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

    private companion object {
        const val SETTLE_MS = 400L
        const val WARM_UP_MS = 1_000L
    }
}
