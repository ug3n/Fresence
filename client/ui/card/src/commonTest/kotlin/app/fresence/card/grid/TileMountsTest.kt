package app.fresence.card.grid

import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.kind
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class TileMountsTest {
    private var shownPage = "shown"
    private var warm = false
    private val mounts = TileMounts(share = 12.milliseconds)

    private fun page(name: String) = TileMountPage(mounts, { shownPage == name }) { warm }

    private fun tile(id: String, col: Int, row: Int): VisibleTile {
        val widget = Widget(place = Place(col = col, row = row, cols = 1, rows = 1))
        return VisibleTile(WidgetView(widget, WidgetState.Absent, device = null), dimmed = false, index = 0, id = id)
    }

    private fun grid(page: TileMountPage, vararg tiles: VisibleTile) = GridMount(page).also {
        mounts.join(it)
        it.want(tiles.toList())
    }

    private fun row(count: Int, name: String = "t") = Array(count) { tile("$name$it", it % 4, it / 4) }

    private fun GridMount.had(tiles: Array<VisibleTile>) = tiles.count { has(it.id) }

    private fun frame(tileCost: Duration, tiles: Int) {
        mounts.nextFrame()
        repeat(tiles) { mounts.spend(tileCost) }
    }

    @Test
    fun aHeavyCardIsSpreadOverFramesInsteadOfHoldingOne() {
        val tiles = row(8)
        val grid = grid(page("shown"), *tiles)
        assertEquals(0, grid.had(tiles))
        frame(5.milliseconds, 1)
        assertEquals(1, grid.had(tiles))
        frame(5.milliseconds, 2)
        assertEquals(3, grid.had(tiles))
        frame(5.milliseconds, 2)
        assertEquals(5, grid.had(tiles))
    }

    @Test
    fun aTileDearerThanTheFrameStillComes() {
        val tiles = row(3)
        val grid = grid(page("shown"), *tiles)
        repeat(3) { frame(40.milliseconds, 1) }
        assertEquals(3, grid.had(tiles))
        assertTrue(grid.whole)
    }

    @Test
    fun tilesComeInReadingOrder() {
        val grid = grid(page("shown"), tile("below", 0, 1), tile("right", 1, 0), tile("left", 0, 0))
        mounts.nextFrame()
        assertTrue(grid.has("left"))
        assertFalse(grid.has("right"))
        assertFalse(grid.has("below"))
    }

    @Test
    fun theShownRoomGoesBeforeANeighbourMountedEarlier() {
        val hidden = row(2, "hidden")
        val shown = row(2, "shown")
        val neighbour = grid(page("neighbour"), *hidden)
        val room = grid(page("shown"), *shown)
        warm = true
        repeat(2) { mounts.nextFrame() }
        assertEquals(2, room.had(shown))
        assertEquals(0, neighbour.had(hidden))
        mounts.nextFrame()
        assertEquals(1, neighbour.had(hidden))
    }

    @Test
    fun aNeighbourWaitsUntilItMayFill() {
        val hidden = row(2)
        val neighbour = grid(page("neighbour"), *hidden)
        mounts.nextFrame()
        assertEquals(0, neighbour.had(hidden))
    }

    @Test
    fun aFrameThatMountsACardTakesOneTile() = runTest {
        val tiles = row(8)
        val grid = grid(page("shown"), *tiles)
        frame(1.milliseconds, 1)
        var mounted = 0
        launch(start = CoroutineStart.UNDISPATCHED) { mounts.card { mounted++ } }
        mounts.nextFrame()
        assertEquals(1, mounted)
        assertEquals(2, grid.had(tiles))
    }

    @Test
    fun anOpenedTileNeverWaits() {
        val tiles = row(3)
        val grid = grid(page("shown"), *tiles)
        assertEquals(listOf("t0", "t1"), tiles.filter { grid.waits(it, opened = "t2", revealed = null) }.map { it.id })
        assertEquals(emptyList(), tiles.filter { grid.waits(it, opened = null, revealed = it.widget.kind) })
    }

    @Test
    fun aTileArrivingOnAWholeGridDoesNotWait() {
        val grid = grid(page("shown"), tile("first", 0, 0))
        mounts.nextFrame()
        grid.want(listOf(tile("first", 0, 0), tile("late", 1, 0)))
        assertTrue(grid.has("late"))
    }
}
