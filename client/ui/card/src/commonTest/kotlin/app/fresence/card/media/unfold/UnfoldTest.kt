package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FOOT = 222f

class UnfoldTest {
    private fun unfold(vararg aspects: Float, limit: Float = 2000f, room: Float = 0f) = Unfold(CARD, FOOT, posts(*aspects), limit, Sizes, room)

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
    fun thePostFillsTheRoomTheClosedCardLeavesUnderItsFirstRow() {
        val open = unfold(1f, 2f, room = 600f)
        assertEquals(FOOT + 600f, open.bottom(0f))
        assertEquals(FOOT + 600f, open.bottom(1f))
        assertEquals(FOOT + 600f, unfold(2f, room = 600f).bottom(0f))
        assertEquals(490f, unfold(0.8f, room = 300f).photo(0f).height)
        assertEquals(300f, unfold(2f, limit = 300f, room = 900f).photo(0f).height)
    }

    @Test
    fun theControlsStandUnderAClip() {
        val open = Unfold(CARD, FOOT, listOf(UnfoldPost(1f), UnfoldPost(1f, bar = 56f)), 2000f, Sizes, room = 600f)
        assertEquals(open.photo(1f).bottom, open.controls(1f).top)
        assertEquals(open.bottom(1f), open.controls(1f).bottom)
        assertEquals(open.bottom(0f), open.bottom(1f))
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
        assertEquals(CARD, tallestPost(CARD, posts(0f, 2f)))
    }

    @Test
    fun aPhotoTallerThanTheSpaceIsCropped() {
        val open = unfold(0.5f, 2f, limit = 300f)
        assertEquals(300f, open.photo(0f).height)
        assertEquals(196f, open.photo(1f).height)
    }
}
