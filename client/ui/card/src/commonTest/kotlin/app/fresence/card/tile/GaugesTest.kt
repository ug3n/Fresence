package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertEquals

class GaugesTest {
    private val gib = 1L shl 30

    @Test
    fun amountKeepsOneDecimalBelowOneHundred() {
        assertEquals("22.3", amount(22 * gib + gib / 3, gib, "."))
        assertEquals("19.5", amount(19 * gib + gib / 2, gib, "."))
        assertEquals("32", amount(32 * gib, gib, "."))
        assertEquals("242", amount(242 * gib + gib / 3, gib, "."))
        assertEquals("4.8", amount(48 * gib / 10, gib, "."))
        assertEquals("2", amount(2 * gib, gib, "."))
        assertEquals("22,3", amount(22 * gib + gib / 3, gib, ","))
    }

    @Test
    fun wholePercentRoundsHalfUpOnThousandths() {
        assertEquals(15, wholePercent(0.145f))
        assertEquals(82, wholePercent(0.815f))
        assertEquals(81, wholePercent(0.81f))
        assertEquals(0, wholePercent(0f))
        assertEquals(100, wholePercent(1f))
    }

    @Test
    fun percentTextRoundsEveryExactHalfUp() {
        listOf(265 to 27, 295 to 30, 525 to 53, 585 to 59, 145 to 15, 815 to 82).forEach { (thousandths, percent) ->
            assertEquals("$percent%", percentText(thousandths / 1000f), "$thousandths thousandths")
        }
    }

    @Test
    fun storageLayoutFollowsTheTileSize() {
        assertEquals(StorageLayout.CELL, storageLayout(1, 1))
        assertEquals(StorageLayout.CELL, storageLayout(2, 1))
        assertEquals(StorageLayout.SQUARE, storageLayout(2, 2))
        assertEquals(StorageLayout.WIDE, storageLayout(4, 1))
    }
}
