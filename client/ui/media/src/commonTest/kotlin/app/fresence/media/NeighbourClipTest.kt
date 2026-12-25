package app.fresence.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class NeighbourClipTest {
    private class Engine : ClipEngine {
        var released = 0

        override fun release() {
            released++
        }
    }

    private fun NeighbourClip.prepared(id: String): Engine {
        prepare(id, "$id.mp4")
        return Engine().also { player!!.engine = it }
    }

    @Test
    fun aSecondClipAheadReleasesThePlayerPreparedForTheFirst() {
        val neighbour = NeighbourClip()
        val first = neighbour.prepared("a")
        val second = neighbour.prepared("b")
        assertEquals(1, first.released)
        assertEquals(0, second.released)
        assertEquals("b", neighbour.id)
    }

    @Test
    fun theClipPagedToTakesThePreparedPlayerWithoutReleasingIt() {
        val neighbour = NeighbourClip()
        val engine = neighbour.prepared("a")
        val player = neighbour.player
        assertSame(player, neighbour.take("a", "a.mp4"))
        assertEquals(0, engine.released)
        assertNull(neighbour.player)
        neighbour.release()
        assertEquals(0, engine.released)
    }

    @Test
    fun closingTheViewerReleasesThePreparedPlayer() {
        val neighbour = NeighbourClip()
        val engine = neighbour.prepared("a")
        neighbour.release()
        assertEquals(1, engine.released)
        assertNull(neighbour.id)
    }
}
