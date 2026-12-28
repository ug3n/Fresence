package app.fresence.card.scene

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import fresence.content.v1.Tap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MOST_CROPPED = 1.15f

/** [unit] is pixels to a scene unit, [at] is where the top left corner of the scene stands in the cell. */
internal class CellDrawing(val image: ImageBitmap, private val unit: Float, private val at: Offset) {
    /** The acts of [scene], the whole tile first and parents before what they hold. */
    fun taps(scene: Scene, measure: (text: String, face: String) -> Float, wallMs: Long, least: Float): List<CellTap> {
        val cell = Size(image.width.toFloat(), image.height.toFloat())
        val whole = scene.tap?.let { CellTap(it, cell.toRect(), scene.spoken(wallMs)) }
        return listOfNotNull(whole) + scene.tapTargets(measure, wallMs).map { target ->
            val box = Rect(target.box.topLeft * unit + at, target.box.bottomRight * unit + at)
            CellTap(target.tap, hitBox(box, least, cell), target.texts.joinToString(", ").ifEmpty { scene.spoken(wallMs) })
        }
    }
}

/** [area] is in pixels of the cell. */
class CellTap(val tap: Tap, val area: Rect, val spoken: String)

internal fun Scene.spoken(wallMs: Long): String = spokenTexts(wallMs).joinToString(", ")

internal fun ScenePlayer.drawCell(width: Int, height: Int, corner: Float): CellDrawing {
    val cell = Size(width.toFloat(), height.toFloat())
    val whole = min(cell.width / extent.width, cell.height / extent.height)
    val covering = max(cell.width / extent.width, cell.height / extent.height)
    val fitted = drawing(whole)
    val across = fitted.edges(columns = true)
    val down = fitted.edges(columns = false)
    val split = (width > fitted.width && across.both) || (height > fitted.height && down.both)
    val unit = if (split && covering / whole <= MOST_CROPPED) covering else whole
    val drawing = if (unit == whole) fitted else drawing(unit)
    val at = Offset(across.place(width - drawing.width), down.place(height - drawing.height))
    val image = picture(width, height) {
        val plate = Path().apply { addRoundRect(RoundRect(cell.toRect(), CornerRadius(corner))) }
        drawPath(plate, plateColor())
        clipPath(plate) { drawImage(drawing, at) }
    }
    return CellDrawing(image, unit, at)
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
