@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class MediaNeighbourClipTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val decoder = FakeClipDecoder(playhead = 1.seconds, length = 20.seconds)
    private lateinit var screen: MediaScreen

    @Test
    fun aClipPagedToStartsFromAPlayerPreparedWhileThePageMoved() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        assertEquals(setOf("a.mp4"), decoder.loudFiles.toSet(), "the opened clip did not play")
        assertEquals(emptyList(), decoder.prepares.toList(), "a clip was prepared before any page moved")
        pageToNext()
        repeat(MOVING_FRAMES) { mainClock.advanceTimeByFrame() }
        waitUntil(timeoutMillis = 2_000) { decoder.prepares.isNotEmpty() }
        assertEquals(listOf("b.mp4"), decoder.prepares.toList(), "the clip ahead was not prepared while its page moved in")
        assertFalse("b.mp4" in decoder.loudFiles, "the clip ahead played before its page came to rest")
        settle()
        assertTrue("b.mp4" in decoder.loudFiles, "the clip paged to did not play once its page settled: ${decoder.loudFiles}")
        assertEquals(listOf("b.mp4"), decoder.prepares.toList(), "the clip paged to was prepared again")
    }

    @Test
    fun aClipPagedToDoesNotWaitForTheSpringTailBeforeItPlays() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pageToNext()
        val pager = checkNotNull(screen.opened.first().screenPager)
        val slop = with(density) { 2.dp.toPx() }
        fun left() = abs(pager.currentPage + pager.currentPageOffsetFraction - pager.targetPage) * (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing)
        var frames = 0
        while (left() > slop && frames < TAIL_FRAMES) {
            assertFalse("b.mp4" in decoder.loudFiles, "the clip paged to played ${left()} px before rest")
            mainClock.advanceTimeByFrame()
            frames++
        }
        assertTrue(
            pager.isScrollInProgress && pager.targetPage == 1,
            "the page did not reach 2 dp of rest while the spring still ran: ${left()} px, frames $frames",
        )
        waitUntil(timeoutMillis = 2_000) { "b.mp4" in decoder.loudFiles }
        assertTrue(pager.isScrollInProgress, "the spring tail ended before the clip was checked")
    }

    private fun ComposeUiTest.pageToNext() {
        onRoot().performTouchInput { down(center) }
        repeat(DRAG_STEPS) { step ->
            onRoot().performTouchInput { moveTo(center - Offset(width * DRAG_SHARE * (step + 1) / DRAG_STEPS, 0f)) }
            mainClock.advanceTimeByFrame()
        }
        onRoot().performTouchInput { up() }
    }

    private fun ComposeUiTest.open() {
        val items = listOf(clipOf("a", start + 1.hours).toReel("a.mp4"), clipOf("b", start + 1.hours).toReel("b.mp4"))
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(decoder)) {
                MaterialTheme {
                    MediaScreenLayout {
                        screen = checkNotNull(LocalMediaScreen.current)
                        HostedViewer(TileSeries(items, emptySet()), 0, Rect(40f, 40f, 120f, 100f), {}, {})
                    }
                }
            }
        }
        settle()
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    private companion object {
        const val DRAG_STEPS = 8
        const val DRAG_SHARE = 0.4f
        const val MOVING_FRAMES = 3
        const val TAIL_FRAMES = 120
        const val SETTLE_MS = 1_000L
    }
}
