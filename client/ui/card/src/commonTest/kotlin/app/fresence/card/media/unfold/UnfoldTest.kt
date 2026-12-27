package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FOOT = 222f
private const val BAR = 56f
private const val ACTIONS = 56f

class UnfoldTest {
    private fun unfold(vararg aspects: Float, limit: Float = 2000f, room: Float = 0f) = Unfold(CARD, FOOT, posts(*aspects), limit, Sizes, room)

    private fun photoAndClip() = Unfold(CARD, FOOT, listOf(UnfoldPost(2f), UnfoldPost(1f, bar = BAR)), 2000f, Sizes)

    @Test
    fun thePhotoUnfoldsUnderTheRowEdgeToEdgeAtItsOwnAspect() {
        val open = unfold(0.8f, 2f)
        assertEquals(Rect(0f, FOOT, CARD, FOOT + 56f), open.row)
        assertEquals(Rect(0f, FOOT + 68f, CARD, FOOT + 68f + 490f), open.photo(0f))
    }

    @Test
    fun everyPostStandsInTheHeightOfTheTallest() {
        val open = unfold(1f, 2f, 0.8f)
        listOf(-0.3f, 0f, 0.5f, 1f, 1.7f, 2f, 2.3f).forEach { assertEquals(490f, open.photo(it).height, "at $it") }
    }

    @Test
    fun thePostFillsTheRoomTheClosedCardLeavesUnderItsFirstRow() {
        assertEquals(FOOT + 600f, unfold(1f, 2f, room = 600f).bottom)
        assertEquals(FOOT + 600f, unfold(2f, room = 600f).bottom)
        assertEquals(490f, unfold(0.8f, room = 300f).photo(0f).height)
        assertEquals(300f, unfold(2f, limit = 300f, room = 900f).photo(0f).height)
    }

    @Test
    fun theControlsStandUnderAClipAtTheBottomOfTheCard() {
        val open = photoAndClip()
        assertEquals(open.photo(1f).bottom, open.controls.top)
        assertEquals(open.bottom, open.controls.bottom)
        assertEquals(open.bottom, open.photo(0f).bottom)
    }

    @Test
    fun thePhotoUncoversTheControlsAsTheClipComes() {
        val open = photoAndClip()
        assertEquals(listOf(0f, BAR / 2, BAR), listOf(0f, 0.5f, 1f).map(open::controlsShown))
        assertEquals(open.bottom - BAR / 2, open.photo(0.5f).bottom)
    }

    @Test
    fun aPictureStandsWhereItsPageRests() {
        val open = photoAndClip()
        assertEquals(Rect(0f, 0f, CARD, CARD + BAR), open.picture(0))
        assertEquals(Rect(0f, 0f, CARD, CARD), open.picture(1))
        assertEquals(open.clipPicture, open.picture(1))
    }

    @Test
    fun onePostHasNoRowAndStandsWhereThePillWas() {
        val open = unfold(1f)
        assertNull(open.row)
        assertEquals(Rect(0f, FOOT, CARD, FOOT + CARD), open.photo(0f))
    }

    @Test
    fun theRowOfActionsStandsUnderThePhotoAndTheSeekBarAndTakesItsHeightFromTheRoomOfTheCard() {
        val clip = listOf(UnfoldPost(2f), UnfoldPost(1f, bar = BAR))
        val open = Unfold(CARD, FOOT, clip, 2000f, Sizes, actionsHeight = ACTIONS)
        assertEquals(photoAndClip().controls, open.controls)
        assertEquals(Rect(0f, open.controls.bottom, CARD, open.controls.bottom + ACTIONS), open.actions)
        assertEquals(open.actions.bottom, open.bottom)
        assertEquals(FOOT + 600f, Unfold(CARD, FOOT, posts(2f), 2000f, Sizes, room = 600f, actionsHeight = ACTIONS).bottom)
        assertEquals(FOOT + 300f, Unfold(CARD, FOOT, posts(0.5f), 300f, Sizes, actionsHeight = ACTIONS).bottom)
    }

    @Test
    fun anUnknownAspectCountsAsSquare() {
        val open = unfold(0f, Float.NaN, -1f, Float.POSITIVE_INFINITY)
        repeat(4) { assertEquals(CARD, open.photo(it.toFloat()).height) }
        assertEquals(CARD, tallestPost(CARD, posts(0f, 2f)))
    }

    @Test
    fun aPhotoTallerThanTheSpaceTakesNoMoreThanTheSpace() {
        assertEquals(300f, unfold(0.5f, 2f, limit = 300f).photo(0f).height)
    }
}
