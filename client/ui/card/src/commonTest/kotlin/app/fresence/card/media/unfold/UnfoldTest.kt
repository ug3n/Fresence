package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FOOT = 222f
private const val ACTIONS = 56f
private const val MEDIA = CARD - 24f
private const val TOP = FOOT + 68f

class UnfoldTest {
    private fun unfold(vararg aspects: Float, limit: Float = 2000f, room: Float = 0f, under: Float = 0f) =
        Unfold(CARD, FOOT, posts(*aspects), limit, Sizes, room, under)

    @Test
    fun thePhotoUnfoldsUnderTheRowBetweenTheEdgesOfTheTilesAtItsOwnAspect() {
        val open = unfold(0.8f, 2f)
        assertEquals(Rect(0f, FOOT, CARD, FOOT + 56f), open.row)
        assertEquals(Rect(12f, TOP, CARD - 12f, TOP + MEDIA / 0.8f), open.photo(0f))
    }

    @Test
    fun theHeightFollowsThePostShownAndEasesBetweenPosts() {
        val open = unfold(1f, 2f, 0.8f)
        assertEquals(
            listOf(MEDIA, MEDIA, MEDIA * 0.75f, MEDIA / 2, MEDIA / 0.8f, MEDIA / 0.8f),
            listOf(-0.3f, 0f, 0.5f, 1f, 2f, 2.3f).map { open.photo(it).height },
        )
    }

    @Test
    fun theCardIsNeverShorterThanClosed() {
        assertEquals(FOOT + 600f, unfold(1f, 2f, room = 600f).bottom(0f))
        assertEquals(TOP + MEDIA, unfold(1f, 2f).bottom(0f))
        assertEquals(MEDIA / 2, unfold(2f, room = 900f).photo(0f).height)
    }

    @Test
    fun theRowOfActionsStandsRightUnderThePostAndMovesWithIt() {
        val open = unfold(2f, 1f, under = ACTIONS)
        listOf(0f, 0.5f, 1f).forEach {
            assertEquals(Rect(0f, open.photo(it).bottom, CARD, open.photo(it).bottom + ACTIONS), open.actions(it), "at $it")
            assertEquals(open.actions(it).bottom, open.bottom(it), "at $it")
        }
    }

    @Test
    fun aPictureStandsWhereItsPageRests() {
        val open = unfold(2f, 1f)
        assertEquals(Rect(0f, 0f, MEDIA, MEDIA / 2), open.picture(0))
        assertEquals(Rect(0f, 0f, MEDIA, MEDIA), open.picture(1))
    }

    @Test
    fun betweenPostsOfTwoHeightsBothPicturesFillTheFrameAroundItsCentre() {
        val open = unfold(2f, 1f)
        assertEquals(Rect(-MEDIA / 4, 0f, MEDIA * 1.25f, MEDIA * 0.75f), open.covering(0, 0.5f))
        assertEquals(Rect(0f, -MEDIA / 8, MEDIA, MEDIA * 0.875f), open.covering(1, 0.5f))
    }

    @Test
    fun aPostAtRestIsNeitherGrownNorMoved() {
        val open = unfold(2f, 0.8f)
        assertEquals(open.picture(0), open.covering(0, 0f))
        assertEquals(open.picture(1), open.covering(1, 1f))
    }

    @Test
    fun onePostHasNoRowAndStandsWhereThePillWas() {
        val open = unfold(1f)
        assertNull(open.row)
        assertEquals(Rect(12f, FOOT, CARD - 12f, FOOT + MEDIA), open.photo(0f))
    }

    @Test
    fun anUnknownAspectCountsAsSquare() {
        val open = unfold(0f, Float.NaN, -1f, Float.POSITIVE_INFINITY)
        repeat(4) { assertEquals(MEDIA, open.photo(it.toFloat()).height) }
        assertEquals(MEDIA, tallestPost(MEDIA, posts(0f, 2f)))
    }

    @Test
    fun aPostTallerThanTheSpaceTakesNoMoreThanTheSpaceWithWhatStandsUnderIt() {
        assertEquals(300f, unfold(0.5f, 2f, limit = 300f).photo(0f).height)
        assertEquals(300f - ACTIONS, unfold(0.5f, limit = 300f, under = ACTIONS).photo(0f).height)
    }
}
