package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class TileSeriesTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")

    @Test
    fun aPhotoSentTwiceIsOneStep() {
        val series = TileSeries(listOf(shot("a", 3, start), shot("a", 3, start), shot("b", 1, start)), emptySet())
        assertEquals(listOf("a", "b"), series.items.map { it.id })
    }
}
