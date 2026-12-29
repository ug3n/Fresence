package app.fresence.card.sticker

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import fresence.content.v1.Paper
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SIDE = 250

class ExchangeFaceTest {
    private val sender = solid(Color.Red)
    private val friend = solid(Color.Blue)

    @Test
    fun anUnansweredExchangeShowsNoPhotoToOthers() {
        assertEquals(listOf(false, false), shown(ExchangeFace()))
    }

    @Test
    fun theSenderSeesTheirOwnPhotoAndNotYetTheFriends() {
        assertEquals(listOf(true, false), shown(ExchangeFace(sender = sender)))
    }

    @Test
    fun anOpenedExchangeShowsBothPhotos() {
        assertEquals(listOf(true, true), shown(ExchangeFace(sender, friend)))
    }

    // The pane centres carry the cover glyphs, so the sample sits to their side.
    private fun shown(face: ExchangeFace): List<Boolean> {
        val art = StickerArt(Paper.PAPER_YELLOW, emptyList(), exchange = face)
        val scene = ImageComposeScene(SIDE, SIDE, Density(1f)) { MaterialTheme { StickerPaper(art, Modifier.size(SIDE.dp), shadowed = false) } }
        val pixels = try {
            scene.render().toComposeImageBitmap().toPixelMap()
        } finally {
            scene.close()
        }
        return listOf(ExchangeSenderPane to Color.Red, ExchangeFriendPane to Color.Blue).map { (pane, photo) ->
            pixels[((pane.center.x + pane.width * 0.3f) * SIDE).toInt(), (pane.center.y * SIDE).toInt()] == photo
        }
    }

    private fun solid(color: Color): ImageBitmap {
        val image = ImageBitmap(64, 48)
        Canvas(image).drawRect(Rect(Offset.Zero, Size(64f, 48f)), Paint().apply { this.color = color })
        return image
    }
}
