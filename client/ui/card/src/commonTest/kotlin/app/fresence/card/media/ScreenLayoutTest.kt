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
