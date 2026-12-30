package app.fresence.card.media

import androidx.compose.runtime.BroadcastFrameClock
import app.fresence.card.tile.SeriesItem
import app.fresence.media.ViewerPhase
import fresence.content.v1.Photo
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ViewerPageSearchTest {
    @Test
    fun thePageUnderThePagerIsSearchedOnceForAllThatAskForIt() = runTest {
        var searched = 0
        val posts = listOf("a", "b", "c").map { SeriesItem.Shot(it, Photo(), "$it.jpg") }
        val counted = object : AbstractList<SeriesItem>() {
            override val size get() = posts.size
            override fun get(index: Int) = posts[index].also { searched++ }
        }
        val viewer = MediaViewerState(1, ViewerPhase.Open(1), backgroundScope + BroadcastFrameClock(), { counted }, 0f, null)
        assertEquals(1f, viewer.position)
        assertTrue(searched > 0, "the search does not read the posts, so it is not counted")
        searched = 0

        repeat(20) { viewer.position + viewer.friendAt }

        assertEquals(0, searched)
    }
}
