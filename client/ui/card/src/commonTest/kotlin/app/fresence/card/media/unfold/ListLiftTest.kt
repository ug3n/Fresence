package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TOP = 48f
private const val ROW_TOP = 504f
private const val TILE_ROW = 94f

class ListLiftTest {
    private val tallest = tallestPhoto(CARD, listOf(0.75f, 1.5f))

    private fun lift(windowHeight: Float, rowTop: Float = ROW_TOP, rowHeight: Float = 56f, tall: Float = tallest) =
        listLift(rowTop, rowHeight, tall, TILE_ROW, Rect(0f, TOP, 1440f, windowHeight), Sizes)

    @Test
    fun withRoomBelowTheListStays() {
        val open = lift(1200f)
        assertEquals(0f, open.lift)
        assertEquals(1200f - 16f - ROW_TOP - 68f, open.photoLimit)
    }

    @Test
    fun theListScrollsUpEnoughForTheTallestPost() {
        val open = lift(1100f, tall = 700f)
        assertEquals(ROW_TOP + 68f + 700f - 1084f, open.lift)
        assertEquals(700f, open.photoLimit)
    }

    @Test
    fun at1440x620OneRowOfTilesStaysAboveTheThumbnailsAndThePhotoIsCropped() {
        val open = lift(620f)
        assertEquals(TOP + Sizes.gap, ROW_TOP - open.lift - TILE_ROW)
        assertEquals(382f, open.photoLimit)
        val photo = Unfold(CARD, ROW_TOP, listOf(0.75f, 1.5f), open.photoLimit, Sizes).photo(0f)
        assertEquals(620f - Sizes.edge, photo.bottom - open.lift)
    }

    @Test
    fun aWindowTooLowForBothGivesUpTheTileRowForAUsablePhoto() {
        val open = lift(380f)
        assertEquals(368f, open.lift)
        assertEquals(160f, open.photoLimit)
    }

    @Test
    fun theThumbnailsNeverLeaveTheWindow() {
        val open = lift(200f)
        assertEquals(ROW_TOP - TOP, open.lift)
        assertEquals(68f, open.photoLimit)
    }

    @Test
    fun onePostTakesNoRowAboveItsPhoto() {
        val open = lift(1100f, rowHeight = 0f, tall = 700f)
        assertEquals(ROW_TOP + 700f - 1084f, open.lift)
        assertEquals(700f, open.photoLimit)
    }

    @Test
    fun aShortPanoramaIsNotLiftedToTheMinimumPhoto() {
        val open = lift(620f, tall = 100f)
        assertEquals(68f + ROW_TOP + 100f - 604f, open.lift)
        assertEquals(100f, open.photoLimit)
    }
}
