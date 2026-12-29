package app.fresence.card.media

import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenLayoutTest {
    private val phone = ScreenMediaRest(room = 844, safeTop = 40, header = 72)

    @Test
    fun aPhotoWithRoomForTheHeaderAboveItIsCentred() = assertEquals(178, phone.top(488))

    @Test
    fun aVerticalClipStartsUnderTheStatusBarInsteadOfHalfUnderTheHeader() = assertEquals(40, phone.top(693))

    @Test
    fun aPictureTallerThanTheRoomUnderTheStatusBarStaysInsideTheScreen() {
        assertEquals(14, phone.top(830))
        assertEquals(0, phone.top(844))
    }

    @Test
    fun aLowPhotoLiesInTheMiddleBetweenTheHeaderAndTheRow() =
        assertEquals(MediaBand(top = 164, height = 488), mediaBand(488, safeTop = 24, header = 56, floor = 736))

    @Test
    fun aVerticalClipRunsFromTheStatusBarToAboveTheRow() =
        assertEquals(MediaBand(top = 24, height = 693), mediaBand(693, safeTop = 24, header = 56, floor = 736))

    @Test
    fun aVerticalClipOnAShortScreenShrinksIntoTheSpaceBetweenTheHeaderAndTheRow() =
        assertEquals(MediaBand(top = 80, height = 460), mediaBand(640, safeTop = 24, header = 56, floor = 540))

    @Test
    fun aHeaderOfALargerFontTakesItsPlaceFromTheMediaAndNotFromTheRow() =
        assertEquals(MediaBand(top = 92, height = 448), mediaBand(640, safeTop = 24, header = 68, floor = 540))

    @Test
    fun aSegmentFillsWithThePlayedPartOfItsPost() {
        val played = { _: Int -> 0.25f }
        assertEquals(listOf(1f, 0.25f, 0f), List(3) { segmentFill(it, 1f, played) })
    }

    @Test
    fun aSegmentFillsWithTheFingerBetweenTwoPosts() {
        val photo = { _: Int -> 1f }
        assertEquals(listOf(1f, 0.5f, 0f), List(3) { segmentFill(it, 0.5f, photo) })
    }
}
