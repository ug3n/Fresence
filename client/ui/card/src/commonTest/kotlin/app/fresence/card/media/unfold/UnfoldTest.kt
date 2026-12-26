package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FOOT = 222f
private const val CLOSED = 261f

class UnfoldTest {
    private fun unfold(vararg aspects: Float, limit: Float = 2000f) = Unfold(CARD, FOOT, aspects.toList(), limit, Sizes)

    @Test
    fun thePhotoUnfoldsUnderTheRowEdgeToEdgeAtItsOwnAspect() {
        val open = unfold(0.8f, 2f)
        assertEquals(Rect(0f, FOOT, CARD, FOOT + 56f), open.row)
        assertEquals(Rect(0f, FOOT + 68f, CARD, FOOT + 68f + 490f), open.photo(0f))
        assertEquals(196f, open.photo(1f).height)
    }

    @Test
    fun theHeightFollowsThePagerBetweenTwoPosts() {
        val open = unfold(1f, 2f)
        assertEquals(294f, open.photo(0.5f).height)
        assertEquals(392f, open.photo(-0.3f).height)
        assertEquals(196f, open.photo(1.3f).height)
    }

    @Test
    fun theCardGrowsFromItsClosedHeightToThePhotosBottom() {
        val open = unfold(1f, 2f)
        assertEquals(0f, open.extra(0f, 0f, CLOSED))
        assertEquals(FOOT + 68f + 392f - CLOSED, open.extra(0f, 1f, CLOSED))
        assertEquals((FOOT + 68f + 392f - CLOSED) / 2, open.extra(0f, 0.5f, CLOSED))
    }

    @Test
    fun onePostHasNoRowAndStandsWhereThePillWas() {
        val open = unfold(1f)
        assertNull(open.row)
        assertEquals(Rect(0f, FOOT, CARD, FOOT + CARD), open.photo(0f))
    }

    @Test
    fun anUnknownAspectCountsAsSquare() {
        val open = unfold(0f, Float.NaN, -1f, Float.POSITIVE_INFINITY)
        repeat(4) { assertEquals(CARD, open.photo(it.toFloat()).height) }
        assertEquals(CARD, tallestPhoto(CARD, listOf(0f, 2f)))
    }

    @Test
    fun aPhotoTallerThanTheSpaceIsCropped() {
        val open = unfold(0.5f, 2f, limit = 300f)
        assertEquals(300f, open.photo(0f).height)
        assertEquals(196f, open.photo(1f).height)
    }
}
