package app.fresence.card.cat

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FreeSpotTest {
    private val need = CatNeed(side = 32f, tall = 48f, clear = 40f)
    private val tile = Rect(12f, 68f, 348f, 140f)
    private val avatar = Rect(12f, 12f, 51f, 52f)

    private fun name(right: Float) = Rect(60f, 12f, right, 32f)

    @Test
    fun theCatSitsInTheMiddleOfATileWithNothingAboveIt() {
        assertEquals(180f, freeSpot(tile, emptyList(), need))
    }

    @Test
    fun theCatKeepsClearOfTheAvatarAndALongName() {
        val at = assertNotNull(freeSpot(tile, listOf(avatar, name(right = 240f)), need))

        assertTrue(at - need.clear >= 240f, "the cat at $at covers the name")
        assertTrue(at + need.side <= tile.right, "the cat at $at hangs over the edge")
    }

    @Test
    fun aNameToTheEdgeOfTheCardLeavesNoSpot() {
        assertNull(freeSpot(tile, listOf(avatar, name(right = 330f)), need))
    }

    @Test
    fun aHeaderAboveTheEarsIsNotInTheWay() {
        val low = tile.translate(0f, 40f)
        assertEquals(180f, freeSpot(low, listOf(name(right = 330f)), need))
    }

    @Test
    fun aTileTooNarrowOrTooCloseToTheTopHasNoSpot() {
        assertNull(freeSpot(Rect(12f, 68f, 70f, 140f), emptyList(), need))
        assertNull(freeSpot(tile.translate(0f, -30f), emptyList(), need))
    }

    @Test
    fun aWishedPlaceIsTakenOnlyWhenItIsFree() {
        val header = listOf(name(right = 200f))

        assertEquals(280f, freeSpot(tile, header, need, wished = 280f))
        assertNull(freeSpot(tile, header, need, wished = 210f))
        assertNull(freeSpot(tile, header, need, wished = 340f))
    }
}
