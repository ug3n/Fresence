package app.fresence.card.scene

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MOST_CROPPED = 1.15f

internal fun ScenePlayer.drawCell(width: Int, height: Int, corner: Float): ImageBitmap {
    val cell = Size(width.toFloat(), height.toFloat())
    val whole = min(cell.width / extent.width, cell.height / extent.height)
    val covering = max(cell.width / extent.width, cell.height / extent.height)
    val fitted = drawing(whole)
    val across = fitted.edges(columns = true)
    val down = fitted.edges(columns = false)
    val split = (width > fitted.width && across.both) || (height > fitted.height && down.both)
    val drawing = if (split && covering / whole <= MOST_CROPPED) drawing(covering) else fitted
    val at = Offset(across.place(width - drawing.width), down.place(height - drawing.height))
    return picture(width, height) {
        val plate = Path().apply { addRoundRect(RoundRect(cell.toRect(), CornerRadius(corner))) }
        drawPath(plate, plateColor())
        clipPath(plate) { drawImage(drawing, at) }
    }
}

private fun ScenePlayer.drawing(scale: Float): ImageBitmap = picture((extent.width * scale).roundToInt(), (extent.height * scale).roundToInt()) { draw(this) }

private fun picture(width: Int, height: Int, draw: DrawScope.() -> Unit) = ImageBitmap(width, height).also {
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(it), Size(width.toFloat(), height.toFloat()), draw)
}

private class Edges(val first: Boolean, val last: Boolean) {
    val both get() = first && last

    fun place(spare: Int): Float = when {
        first == last -> spare / 2
        first -> 0
        else -> spare
    }.toFloat()
}

private fun ImageBitmap.edges(columns: Boolean): Edges {
    fun drawn(x: Int, y: Int): Boolean {
        val line = if (columns) toPixelMap(x, 0, 1, height) else toPixelMap(0, y, width, 1)
        return (0 until line.width).any { i -> (0 until line.height).any { line[i, it].alpha > 0f } }
    }
    return Edges(drawn(0, 0), drawn(width - 1, height - 1))
}
