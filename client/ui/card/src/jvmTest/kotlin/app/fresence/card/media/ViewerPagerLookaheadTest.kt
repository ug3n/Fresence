package app.fresence.card.media

import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.SeriesItem
import app.fresence.media.ViewerPhase
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Photo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SWIPED_PAGE_SHARE = 0.77f

@OptIn(ExperimentalTestApi::class)
class ViewerPagerLookaheadTest {
    @Test
    fun aSwipeInAViewerOpenedFromATileInALookaheadScopeSettlesOnTheNextPage() = runComposeUiTest {
        val items = listOf("a", "b").map { SeriesItem.Shot(it, Photo(), "$it.jpg") }
        lateinit var viewer: MediaViewerState
        lateinit var scope: CoroutineScope
        var fling: TargetedFlingBehavior? = null
        setContent {
            scope = rememberCoroutineScope()
            viewer = rememberSeriesViewer("post", 0, { ViewerPhase.Closed }) { items }
            if (viewer.phase == ViewerPhase.Closed) {
                LookaheadScope { HorizontalPager(viewer.pager, Modifier.size(120.dp, 80.dp)) { Box(Modifier.size(120.dp, 80.dp)) } }
            } else {
                fling = PagerDefaults.flingBehavior(viewer.pager, PagerSnapDistance.atMost(1))
                HorizontalPager(viewer.pager, Modifier.size(300.dp, 500.dp)) { Box(Modifier.size(300.dp, 500.dp)) }
            }
        }
        runOnIdle { viewer.showFullScreen(true) }
        waitForIdle()
        val pager = viewer.pager
        runOnIdle {
            scope.launch {
                pager.scroll {
                    scrollBy(SWIPED_PAGE_SHARE * (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing))
                    with(checkNotNull(fling)) { performFling(0f) }
                }
            }
        }
        waitForIdle()
        assertEquals(1 to 0f, pager.currentPage to pager.currentPageOffsetFraction, "the swipe stopped between pages")
    }
}
