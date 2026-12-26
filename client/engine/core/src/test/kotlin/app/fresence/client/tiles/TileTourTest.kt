package app.fresence.client.tiles

import app.fresence.client.TestClock
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTour
import app.fresence.model.scene.TourTile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class TileTourTest {
    private val words = mapOf("label" to "Label", "value" to "soon", "unit" to "km", "foot" to "later")

    private fun TestScope.tour() = LocalTileTour(TestClock(testScheduler), StandardTestDispatcher(testScheduler))

    private suspend fun TileTour.scene(tile: TourTile, size: TileSize = TileSize(2, 1), knobs: Map<String, KnobValue> = emptyMap()) =
        draw(tile, size, words, knobs).first()

    @Test
    fun everyTileDrawsAtEverySize() = runTest {
        for (tile in TourTile.entries) {
            val sizes = if (tile == TourTile.Walk) TILE_SIZES else listOf(TileSize(2, 1))
            for (size in sizes) {
                val runner = TileRunner(tile.name, resource("tour/${tile.name}.js"))
                val drawn = runner.render(TileInput(size.cols, size.rows, now = 0))
                assertEquals(null, (drawn as? TileResult.Failed)?.problem?.describe(), "$tile ${size.cols}x${size.rows}")
            }
        }
    }

    @Test
    fun aTapChangesWhatTheTileShows() = runTest {
        val taps = listOf(
            Triple(TourTile.Coffee, "cup", null),
            Triple(TourTile.Lunch, "pick", KnobValue.Amount(2.0)),
        )
        val tour = tour()
        for ((tile, act, value) in taps) {
            val before = tour.scene(tile)
            tour.act(tile, act, value)
            assertNotEquals(before, tour.scene(tile), "$tile")
        }
    }

    @Test
    fun quickTapsAllCount() = runTest {
        val slow = tour()
        repeat(5) { slow.act(TourTile.Coffee, "cup", null) }
        val quick = tour()
        List(5) { launch { quick.act(TourTile.Coffee, "cup", null) } }.forEach { it.join() }
        assertEquals(slow.scene(TourTile.Coffee), quick.scene(TourTile.Coffee))
    }

    @Test
    fun aKnobChangesTheTile() = runTest {
        val tour = tour()
        val few = tour.scene(TourTile.Watering, knobs = mapOf("petals" to KnobValue.Amount(3.0)))
        val many = tour.scene(TourTile.Watering, knobs = mapOf("petals" to KnobValue.Amount(13.0)))
        assertNotEquals(few, many)
    }

    @Test
    fun theMusicTileMoves() = runTest {
        val drawn = tour().scene(TourTile.Music).toString()
        assertEquals(true, "loop=" in drawn, drawn)
    }
}
