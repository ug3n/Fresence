package app.fresence.card.sticker

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.Sticker

fun stickerPicture(sticker: Sticker, width: Int, height: Int, fonts: FontFamily.Resolver, font: FontFamily): ImageBitmap? {
    val art = stickerArt(sticker) ?: return null
    val density = Density(1f)
    val pen = MarkPen(TextMeasurer(fonts, density, LayoutDirection.Ltr), font)
    val picture = ImageBitmap(width, height)
    val room = stickerSquare(width.toFloat(), height.toFloat())
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(picture), Size(width.toFloat(), height.toFloat())) {
        inset(room.left, room.top, width - room.right, height - room.bottom) {
            drawPaperBody(stickerShape(art.paper, art.shape), paperColor(art.paper)) {
                drawArt(art, stickerSquare(size.width, size.height).inset(), pen)
            }
        }
    }
    return picture
}
