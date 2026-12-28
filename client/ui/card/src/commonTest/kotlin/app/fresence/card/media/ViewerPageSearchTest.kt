package app.fresence.card.media

import androidx.compose.runtime.BroadcastFrameClock
import app.fresence.card.tile.SeriesItem
import app.fresence.media.ViewerPhase
import fresence.content.v1.Photo
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ViewerPageSearchTest {
    @Test
    fun thePageUnderThePagerIsSearchedOnceForAllThatAskForIt() = runTest {
        var searched = 0
        val posts = listOf("a", "b", "c").map { SeriesItem.Shot(it, Photo(), "$it.jpg") }
        val items = {
            searched++
            posts
        }
        val viewer = MediaViewerState(1, ViewerPhase.Open(1), backgroundScope + BroadcastFrameClock(), items, 0f, null)
        assertEquals(1f, viewer.position)
        searched = 0

        repeat(20) { viewer.position + viewer.friendAt }

        assertEquals(0, searched)
    }
}
