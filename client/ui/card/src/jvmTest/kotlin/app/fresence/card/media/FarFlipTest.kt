package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.media.ViewerPhase
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.Photo
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val POSTS = 10
private const val FRAME = 16L
private const val MID_SLIDE_FRAMES = 6

@OptIn(ExperimentalTestApi::class)
class FarFlipTest {
    private val items = List(POSTS) { SeriesItem.Shot("p$it", Photo(), "$it.jpg") }
    private lateinit var viewer: MediaViewerState
    private val shown = mutableListOf<String?>()
    private val landed = mutableListOf<String?>()

    private fun ComposeUiTest.openInCard() {
        val place = CardMediaPlace()
        setContent {
            viewer = rememberSeriesViewer("post", 0, { ViewerPhase.Closed }, place) { items }
            LaunchedEffect(viewer) { snapshotFlow { viewer.shown?.id }.collect { shown += it } }
            LaunchedEffect(viewer) { snapshotFlow { viewer.landed?.id }.collect { landed += it } }
            LaunchedEffect(viewer) { viewer.followPages() }
            HorizontalPager(viewer.pager, Modifier.size(300.dp, 200.dp), beyondViewportPageCount = 1, key = { items[it].id }) {
                Box(Modifier.size(300.dp, 200.dp))
            }
        }
        runOnIdle { viewer.showFullScreen(true) }
        waitForIdle()
        shown.clear()
        landed.clear()
    }

    private fun onScreen(): Map<String, Float> {
        val pager = viewer.pager
        val pitch = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
        return pager.layoutInfo.visiblePagesInfo
            .filter { abs(it.offset) < pitch }
            .associate { viewer.drawnOn(items[it.index]).id to it.offset.toFloat() / pitch }
    }

    @Test
    fun aFarFlipShowsNoPostBetween() = runComposeUiTest {
        openInCard()
        runOnIdle { viewer.pick(7) }
        waitForIdle()
        assertEquals(listOf<String?>("p7"), shown)
        assertEquals(listOf<String?>("p7"), landed)
        assertEquals(7 to 0f, viewer.pager.currentPage to viewer.pager.currentPageOffsetFraction)
        assertEquals(ViewerPhase.Open(7), viewer.phase)
    }

    @Test
    fun aFarFlipSlidesOnePitchFromThePostBeingLeft() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(MID_SLIDE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
        assertEquals(setOf("p0", "p7"), onScreen().keys)
        assertTrue(viewer.pager.isScrollInProgress)
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals("p6", viewer.drawnOn(items[6]).id)
    }

    @Test
    fun aFlipDuringAFlipKeepsThePostOnScreenInPlace() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(MID_SLIDE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
        val before = onScreen()
        viewer.pick(3)
        assertEquals("p3", viewer.shown?.id)
        mainClock.advanceTimeBy(FRAME)
        val after = onScreen()
        val kept = before.minBy { abs(it.value) }
        assertTrue(abs(checkNotNull(after[kept.key]) - kept.value) < 0.2f, "$before then $after")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(listOf<String?>("p7", "p3"), shown)
        assertEquals(listOf<String?>("p3"), landed)
        assertEquals(3, viewer.pager.currentPage)
    }

    @Test
    fun aFlipBackMidSlideReturnsToThePostStillOnScreen() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(2) { mainClock.advanceTimeBy(FRAME) }
        viewer.pick(0)
        mainClock.advanceTimeBy(FRAME)
        assertTrue(abs(checkNotNull(onScreen()["p0"])) < 0.5f, "${onScreen()}")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(listOf<String?>("p7", "p0"), shown)
        assertEquals(0 to 0f, viewer.pager.currentPage to viewer.pager.currentPageOffsetFraction)
    }
}
