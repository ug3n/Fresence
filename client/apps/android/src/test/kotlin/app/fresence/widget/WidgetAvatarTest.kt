package app.fresence.widget

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetAvatarTest {
    @Test
    fun listStripHeroAndPhotoAvatarsUseTheirDrawnPixelSize() {
        assertEquals(40, px(40.dp, 1f))
        assertEquals(105, px(40.dp, 2.625f))
        assertEquals(120, px(40.dp, 3f))
        assertEquals(85, px(stripAvatar(52.dp, 46.dp), 2.5f))
        assertEquals(96, px(32.dp, 3f))
        assertEquals(108, px(36.dp, 3f))
    }

    @Test
    fun fractionalPixelsRoundAndTinyAvatarsKeepOnePixel() {
        assertEquals(87, px(34.5.dp, 2.52f))
        assertEquals(1, px(0.1.dp, 1f))
    }

    @Test
    fun aLandscapePictureUsesTheCenteredSquare() {
        assertEquals(Rect(50f, 0f, 350f, 300f), avatarSourceRect(400, 300))
    }

    @Test
    fun aPortraitPictureUsesTheCenteredSquare() {
        assertEquals(Rect(0f, 50f, 300f, 350f), avatarSourceRect(300, 400))
    }

    @Test
    fun aSquarePictureKeepsItsWholeSource() {
        assertEquals(Rect(0f, 0f, 256f, 256f), avatarSourceRect(256, 256))
    }

    @Test
    fun anOddExtraPixelIsSplitBetweenBothEdges() {
        assertEquals(Rect(0.5f, 0f, 256.5f, 256f), avatarSourceRect(257, 256))
        assertEquals(Rect(0f, 0.5f, 256f, 256.5f), avatarSourceRect(256, 257))
    }
}
