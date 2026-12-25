package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.VIEWER_METER
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.TileTime
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.runSkikoComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class TilelessSeekTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")

    @Test
    fun aSeekInTheTilelessViewerResumesOnlyOnTheReachedFrame() = runSkikoComposeUiTest(PhoneWindow) {
        val reached = CompletableDeferred<Unit>()
        val frame = solid(Color.Green)
        lateinit var decoder: FakeClipDecoder
        decoder = FakeClipDecoder(
            playhead = 2.seconds,
            length = LENGTH,
            playing = { file, from, show ->
                show(frame, from ?: 2.seconds, LENGTH)
                decoder.pauses.getValue(file).drop(1).filterNotNull().collect {
                    reached.await()
                    show(frame, it, LENGTH)
                }
            },
        )
        val items = listOf(reel("a", 2, start), shot("b", 1, start))
        mainClock.autoAdvance = false
        setContent {
            val series = remember(items) { TileSeries(items, emptySet()) {} }
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(decoder)) {
                MaterialTheme { WithFullScreen(on = true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
        advance(CARD_RESIZE_MS.milliseconds * 4)
        advance(1.seconds)
        val held = decoder.pauses.getValue("a.mp4")
        assertNull(held.value, "the clip is not playing before the tap")
        val meter = onNodeWithTag(VIEWER_METER, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(Offset(meter.left + meter.width * 0.75f, meter.center.y)) }
        val before = List(HOLD_FRAMES) {
            advance(FRAME)
            held.value
        }
        assertTrue(before.all { it != null }, "the clip resumed before the player reached the frame: $before")
        reached.complete(Unit)
        advance(1.seconds)
        assertNull(held.value, "the clip did not resume after the player reached the frame")
    }

    @Test
    fun aSeekTicksOnceAtEachEndOfTheClip() = runSkikoComposeUiTest(PhoneWindow) {
        val felt = FeltHaptics()
        val frame = solid(Color.Green)
        lateinit var decoder: FakeClipDecoder
        decoder = FakeClipDecoder(
            playhead = 2.seconds,
            length = LENGTH,
            playing = { file, from, show ->
                show(frame, from ?: 2.seconds, LENGTH)
                decoder.pauses.getValue(file).filterNotNull().collect { show(frame, it, LENGTH) }
            },
        )
        val items = listOf(reel("a", 2, start), shot("b", 1, start))
        mainClock.autoAdvance = false
        setContent {
            val series = remember(items) { TileSeries(items, emptySet()) {} }
            TileTime(start, LocalHaptics provides felt.haptics, *LocalCardAmbient providesWithMedia CardAmbient(decoder)) {
                MaterialTheme { WithFullScreen(on = true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
        advance(CARD_RESIZE_MS.milliseconds * 4)
        advance(1.seconds)
        val meter = onNodeWithTag(VIEWER_METER, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun ends() = felt.played.count { it == Haptic.SEEK_END }
        fun slide(x: Float) = onRoot().performTouchInput { moveTo(Offset(x, meter.center.y)) }
        onRoot().performTouchInput { down(meter.center) }
        assertEquals(0, ends())
        slide(meter.right + 5f)
        slide(meter.right + 20f)
        assertEquals(1, ends())
        slide(meter.center.x)
        slide(meter.left - 5f)
        assertEquals(2, ends())
        onRoot().performTouchInput { up() }
        onRoot().performTouchInput { down(Offset(meter.left, meter.center.y)) }
        onRoot().performTouchInput { up() }
        assertEquals(2, ends(), "a seek that starts at the end is not an arrival")
    }

    private fun androidx.compose.ui.test.ComposeUiTest.advance(by: Duration) {
        mainClock.advanceTimeBy(by.inWholeMilliseconds)
        waitForIdle()
    }

    private fun solid(color: Color) = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color }) }

    private companion object {
        val LENGTH = 10.seconds
        val FRAME = 16.milliseconds
        const val HOLD_FRAMES = 10
    }
}
