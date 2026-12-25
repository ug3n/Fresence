@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onFirst
import app.fresence.ui.Packs
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.RestCheck
import app.fresence.uikit.chaos
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val TOUCHES = 150
private const val SEED = 20261118
private const val MAX_WAIT_FRAMES = 45
private const val SETTLE_MS = 3_000L
private const val REACH_PAGES = 0.9f
private const val PASS_PX = 1f
private const val MIN_MOVED = 20
private const val MOVED = "moved"

@OptIn(ExperimentalTestApi::class)
class PackPagerChaosTest {
    @Test
    fun twitchyTouchesOnThePackPagerSettleOnAPageBesideWhereTheyLetGoAndNeverPassIt() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(Size(PHONE_WIDTH.toFloat(), PHONE_HEIGHT.toFloat()), testTimeout = twitchyTimeout(touches)) { twitchyPager(touches) }
    }

    private fun ComposeUiTest.twitchyPager(touches: Int) {
        val pages = List(PAGE_SETS) { Packs }.flatten()
        lateinit var pager: PagerState
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            pager = rememberPagerState { pages.size }
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme { PackPicker(null, TestPlatform.builtinSources, pages, PackActions(onTake = {}, onOwn = {}), pager = pager) }
            }
        }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SETTLE_MS)
        val horizontal = SemanticsMatcher("scrolls sideways") { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
        val pagerNode = onAllNodes(horizontal).onFirst()
        val width = pagerNode.fetchSemanticsNode().size.width.toFloat()

        fun position() = pager.currentPage + pager.currentPageOffsetFraction

        fun pagePx() = (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing).toFloat()

        val pagerAtRest = RestCheck("pager") { "scrolling".takeIf { pager.isScrollInProgress } }
        val run = chaos(SEED, touches, listOf(MOVED), cancels = true, rest = listOf(pagerAtRest)) {
            val before = position()
            twitch(pagerNode, width * REACH_PAGES)
            frame()
            val released = position()
            val what = "${what()}, let go at $released (the touch began at $before)"
            val target = pager.targetPage.toFloat()
            assertTrue(target == floor(released) || target == ceil(released), "$what heads for page $target")
            val toward = sign(target - released)
            wait(MAX_WAIT_FRAMES) {
                val past = (position() - target) * toward * pagePx()
                assertTrue(past <= PASS_PX, "$what passes page $target by $past px")
                if (released == target) assertEquals(released, position(), "$what is pulled after the up")
            }
            val rested = !pager.isScrollInProgress
            if (rested) {
                val off = abs(pager.currentPageOffsetFraction) * pagePx()
                assertTrue(off <= PASS_PX, "$what rests $off px off page ${pager.currentPage}")
                assertTrue(pager.currentPage in pages.indices, "$what rests on page ${pager.currentPage} of ${pages.size}")
            }
            if (pager.currentPage != floor(before).toInt()) played(MOVED)
            rested
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0f, pager.currentPageOffsetFraction, "the pager rests on a page boundary")
        assertTrue(!pager.isScrollInProgress, "the pager rests")
        if (run.fixed) assertTrue(run.count(MOVED) >= MIN_MOVED, "only ${run.count(MOVED)} touches changed the page")
    }
}

private const val PAGE_SETS = 3
