package app.fresence.card.media

import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenLayoutTest {
    private val phone = ScreenMediaRest(room = 844, safeTop = 24, header = 56, floor = 736)

    @Test
    fun aPictureMovesFromTheMiddleOfTheScreenToItsBand() {
        assertEquals(164 - 178, phone.shift(488))
        assertEquals(24 - 75, phone.shift(693))
    }

    @Test
    fun aPictureTallerThanTheSpaceMovesUnderTheStatusBar() = assertEquals(24, phone.shift(844))

    @Test
    fun aLowPhotoLiesInTheMiddleBetweenTheHeaderAndTheRow() =
        assertEquals(MediaBand(top = 164, height = 488), mediaBand(488, safeTop = 24, header = 56, floor = 736))

    @Test
    fun aVerticalClipRunsFromTheStatusBarToAboveTheRow() =
        assertEquals(MediaBand(top = 24, height = 693), mediaBand(693, safeTop = 24, header = 56, floor = 736))

    @Test
    fun aVerticalClipOnAShortScreenShrinksUnderTheHeaderAndStaysUnderTheStatusBar() =
        assertEquals(MediaBand(top = 24, height = 516), mediaBand(640, safeTop = 24, header = 56, floor = 540))

    @Test
    fun aMediaTallerThanTheSpaceByALittleDoesNotJumpUnderTheHeader() =
        assertEquals(MediaBand(top = 24, height = 516), mediaBand(520, safeTop = 24, header = 56, floor = 540))

    @Test
    fun aHeaderOfALargerFontTakesItsPlaceFromTheMediaAndNotFromTheRow() =
        assertEquals(MediaBand(top = 116, height = 400), mediaBand(400, safeTop = 24, header = 68, floor = 540))
}
