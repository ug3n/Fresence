package app.fresence.card.media

import androidx.compose.runtime.BroadcastFrameClock
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.media.ViewerPhase
import fresence.content.v1.Photo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ViewerPlaceTest {
    private val items = listOf("a", "b").map { SeriesItem.Shot(it, Photo(), "$it.jpg") }

    private val TestScope.frames: CoroutineScope get() = backgroundScope + BroadcastFrameClock()

    private fun MediaScreen.viewer(place: CardMediaPlace?, initial: ViewerPhase = ViewerPhase.Closed) =
        MediaViewerState(0, initial, scope, { items }, 0f, this, place).also { register(it) }

    @Test
    fun aViewerInACardIsNotDrawnOverTheWindow() = runTest {
        val screen = MediaScreen(frames)
        val place = CardMediaPlace()
        val viewer = screen.viewer(place)
        assertNull(place.viewer)

        viewer.showFullScreen(true)

        assertEquals(viewer, place.viewer)
        assertEquals(emptyList(), screen.overlays)
        assertEquals(viewer, screen.shown)
    }

    @Test
    fun aViewerWithNoPlaceIsDrawnOverTheWindow() = runTest {
        val screen = MediaScreen(frames)
        val viewer = screen.viewer(place = null)
        viewer.showFullScreen(true)
        assertEquals(listOf(viewer), screen.overlays)
    }

    @Test
    fun anOpenViewerKeepsItsPlaceWhenTheWindowTurnsNarrow() = runTest {
        val screen = MediaScreen(frames)
        val place = CardMediaPlace()
        val viewer = screen.viewer(place)
        viewer.showFullScreen(true)

        viewer.offeredPlace = null

        assertEquals(place, viewer.place)
        assertEquals(emptyList(), screen.overlays)
    }

    @Test
    fun aViewerMadeInANarrowWindowOpensInTheCardOnceTheWindowIsWide() = runTest {
        val screen = MediaScreen(frames)
        val place = CardMediaPlace()
        val viewer = screen.viewer(place = null)
        viewer.offeredPlace = place

        viewer.showFullScreen(true)

        assertEquals(viewer, place.viewer)
        assertEquals(emptyList(), screen.overlays)
    }

    @Test
    fun aRestoredViewerTakesItsCardAndTheNextOneTakesItOver() = runTest {
        val screen = MediaScreen(frames)
        val place = CardMediaPlace()
        val restored = screen.viewer(place, ViewerPhase.Open(0))
        assertEquals(restored, place.viewer)

        val next = screen.viewer(place)
        next.showFullScreen(true)

        assertEquals(next, place.viewer)
        assertEquals(false, restored.showing)
    }

    @Test
    fun aViewerThatLeftTheScreenLeavesItsCard() = runTest {
        val screen = MediaScreen(frames)
        val place = CardMediaPlace()
        val viewer = screen.viewer(place)
        place.viewer = viewer

        screen.unregister(viewer)

        assertNull(place.viewer)
    }
}
