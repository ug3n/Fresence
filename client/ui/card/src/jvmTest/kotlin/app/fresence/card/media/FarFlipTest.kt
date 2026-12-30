package app.fresence.card.media

import androidx.compose.foundation.MutatePriority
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val POSTS = 10
private const val FRAME = 16L
private const val SETTLING_FRAMES = 120
private const val MID_FADE_FRAMES = 6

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
    fun aFarFlipFadesFromThePostBeingLeft() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(MID_FADE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
        assertEquals(setOf("p0", "p7"), viewer.stack.drawn.keys)
        assertTrue(viewer.paging)
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(mapOf("p7" to 1f), viewer.stack.drawn)
    }

    @Test
    fun aFlipDuringAFlipFadesFromBothPostsOnScreen() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(MID_FADE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
        val before = viewer.stack.drawn
        viewer.pick(3)
        assertEquals("p3", viewer.shown?.id)
        mainClock.advanceTimeBy(FRAME)
        val after = viewer.stack.drawn
        assertTrue(before.all { (id, share) -> abs(after.getValue(id) - share) < 0.2f }, "$before then $after")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(listOf<String?>("p7", "p3"), shown)
        assertEquals(listOf<String?>("p3"), landed)
        assertEquals(3, viewer.pager.currentPage)
    }

    @Test
    fun aFlipWhileTheHandHoldsThePagerTakesItFromTheHand() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(4)
        repeat(MID_FADE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
        lateinit var hand: Job
        runOnUiThread {
            hand = CoroutineScope(Dispatchers.Unconfined).launch {
                viewer.pager.scroll(MutatePriority.UserInput) {
                    scrollBy(120f)
                    awaitCancellation()
                }
            }
        }
        mainClock.advanceTimeBy(FRAME)
        val held = viewer.stack.drawn
        assertEquals(setOf("p0", "p4"), held.keys)
        runOnUiThread { viewer.pick(1) }
        assertEquals("p1", viewer.shown?.id)
        assertEquals(held, viewer.stack.drawn)
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(hand.isCancelled)
        assertEquals(mapOf("p1" to 1f), viewer.stack.drawn)
        assertEquals(ViewerPhase.Open(1), viewer.phase)
    }

    @Test
    fun aFlipPushesThePostBeingLeftOutToItsSide() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        for ((page, side) in listOf(4 to 1f, 1 to -1f)) {
            val leaving = "p${viewer.heading}"
            runOnUiThread { viewer.pick(page) }
            repeat(MID_FADE_FRAMES) { mainClock.advanceTimeBy(FRAME) }
            val stands = viewer.stack.stands
            assertEquals(side, stands.getValue("p$page") - stands.getValue(leaving), 0.001f)
            assertTrue(stands.getValue(leaving) * side < 0f, "$stands")
            repeat(SETTLING_FRAMES) { mainClock.advanceTimeBy(FRAME) }
            assertEquals(mapOf("p$page" to 1f), viewer.stack.drawn)
        }
    }

    @Test
    fun aFlipBackMidFadeReturnsToThePostStillOnScreen() = runComposeUiTest {
        openInCard()
        mainClock.autoAdvance = false
        viewer.pick(7)
        repeat(2) { mainClock.advanceTimeBy(FRAME) }
        viewer.pick(0)
        mainClock.advanceTimeBy(FRAME)
        assertTrue(viewer.stack.drawn.getValue("p0") > 0.5f, "${viewer.stack.drawn}")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(listOf<String?>("p7", "p0"), shown)
        assertEquals(0 to 0f, viewer.pager.currentPage to viewer.pager.currentPageOffsetFraction)
    }
}
