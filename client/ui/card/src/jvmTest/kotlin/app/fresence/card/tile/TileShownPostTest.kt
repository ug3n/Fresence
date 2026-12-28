package app.fresence.card.tile

import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertEquals

class TileShownPostTest {
    private val items = listOf("first", "second").map { SeriesItem.Shot(it, Photo(), null) }

    @Test
    fun aTileStandsOnTheFirstPostThoughOnlyALaterOneIsUnseen() {
        assertEquals(items.first(), TileSeries(items, seen = setOf("first")).shown(null))
    }
}
