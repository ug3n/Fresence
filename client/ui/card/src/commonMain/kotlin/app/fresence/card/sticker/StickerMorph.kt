package app.fresence.card.sticker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

class PaperSide(val art: StickerArt, val faceAlpha: () -> Float, val extra: DrawScope.(Rect) -> Unit = {})

@Composable
fun MorphingPaper(from: PaperSide, to: PaperSide, progress: () -> Float, modifier: Modifier = Modifier) {
    val fromPaper = tonedPaper(from.art.paper)
    val toPaper = tonedPaper(to.art.paper)
    val shadow = paperShadowAlpha()
    val shape = MorphShape(from.art.reach(), to.art.reach(), progress)
    Box(modifier) {
        Canvas(Modifier.matchParentSize().paperShadow(shape) { shadow }) {
            drawPaperBody(shape, lerp(fromPaper, toPaper, progress().coerceIn(0f, 1f))) {}
        }
        Face(from, shape)
        Face(to, shape)
    }
}

@Composable
private fun BoxScope.Face(side: PaperSide, shape: Shape) {
    val marks = paperMarks(side.art)
    Canvas(Modifier.matchParentSize().graphicsLayer { alpha = side.faceAlpha() }) {
        val square = stickerSquare(size.width, size.height).inset()
        clipPath(Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@Canvas)) }) {
            marks(square)
            side.extra(this, square)
        }
    }
}

private fun StickerArt.reach(): FloatArray = stickerReach(shape, mechanic)

private class MorphShape(private val from: FloatArray, private val to: FloatArray, private val progress: () -> Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val at = progress()
        return OutlineShape(List(RAYS) { CutOrigin + rayWay(it) * lerp(from[it], to[it], at) }).createOutline(size, layoutDirection, density)
    }
}

internal fun rayWay(ray: Int): Offset {
    val angle = ray * 2 * PI.toFloat() / RAYS
    return Offset(cos(angle), sin(angle))
}

// Holds only for a cut that is star-shaped around CutOrigin: a ray has to meet the rim once.
internal fun reachOf(rim: List<Offset>): FloatArray {
    val reach = FloatArray(RAYS)
    var a = rim.last() - CutOrigin
    for (point in rim) {
        val b = point - CutOrigin
        val edge = b - a
        val start = rayAt(a)
        val turn = (rayAt(b) - start).let { it - RAYS * floor(it / RAYS + 0.5f) }
        val first = ceil(minOf(start, start + turn) - RAY_ROUNDING).toInt()
        val last = floor(maxOf(start, start + turn) + RAY_ROUNDING).toInt()
        for (ray in first..last) {
            val across = rayWay(ray).cross(edge)
            if (abs(across) > PARALLEL) reach[ray.mod(RAYS)] = a.cross(edge) / across
        }
        a = b
    }
    return reach
}

private fun rayAt(p: Offset): Float = atan2(p.y, p.x) * RAYS / (2 * PI.toFloat())

private fun Offset.cross(other: Offset): Float = x * other.y - y * other.x

private const val RAY_ROUNDING = 1e-3f
private const val PARALLEL = 1e-9f
