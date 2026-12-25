package app.fresence.ui.room.clip

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Cubic
import app.fresence.card.tile.polygon
import app.fresence.media.TileMorph
import fresence.content.v1.TileShape
import fresence.local.v1.ViewfinderShape
import kotlin.math.abs

private const val CIRCLE_ROUNDING = 0.5f
private const val WIDE_MARGIN = 0.25f
private const val CIRCLE_RIM = 0.8536f
private const val CORNER_RIM = 0.2929f
private const val RIM_SAMPLES = 8

internal val ViewfinderShape.tileShape: TileShape?
    get() = when (this) {
        ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE -> TileShape.TILE_SHAPE_CIRCLE
        ViewfinderShape.VIEWFINDER_SHAPE_COOKIE -> TileShape.TILE_SHAPE_COOKIE
        ViewfinderShape.VIEWFINDER_SHAPE_CLOVER -> TileShape.TILE_SHAPE_CLOVER
        else -> null
    }

// The point of the outline towards its top right, in a square of `side` pixels.
internal fun Density.rimPoint(shape: ViewfinderShape, side: Float): Offset {
    if (shape == ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE) return Offset(side * CIRCLE_RIM, side * (1f - CIRCLE_RIM))
    val polygon = shape.tileShape?.polygon ?: run {
        val back = ClipFrameCorner.toPx() * CORNER_RIM
        val top = if (shape == ViewfinderShape.VIEWFINDER_SHAPE_WIDE) side * WIDE_MARGIN else 0f
        return Offset(side - back, top + back)
    }
    return polygon.cubics.asSequence()
        .flatMap { cubic -> (0..RIM_SAMPLES).asSequence().map { cubic.at(it.toFloat() / RIM_SAMPLES) } }
        .filter { it.x > 0.5f && it.y < 0.5f }
        .minBy { abs((it.x - 0.5f) - (0.5f - it.y)) } * side
}

private fun Cubic.at(t: Float): Offset {
    val u = 1f - t
    return Offset(
        u * u * u * anchor0X + 3 * u * u * t * control0X + 3 * u * t * t * control1X + t * t * t * anchor1X,
        u * u * u * anchor0Y + 3 * u * u * t * control0Y + 3 * u * t * t * control1Y + t * t * t * anchor1Y,
    )
}

internal class ViewfinderFrame(private val shape: ViewfinderShape) {
    private val morph = shape.tileShape?.polygon?.let { TileMorph(it, CIRCLE_ROUNDING) }

    // `landed` runs from the shape at rest (0) to the circle of the record button (1).
    fun at(landed: Float): Shape = object : Shape {
        override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
            morph?.let { return Outline.Generic(it.pathIn(size, 1f - landed)) }
            val half = size.minDimension / 2
            val corner = if (shape == ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE) half else lerp(with(density) { ClipFrameCorner.toPx() }, half, landed)
            val margin = if (shape == ViewfinderShape.VIEWFINDER_SHAPE_WIDE) size.height * WIDE_MARGIN * (1f - landed) else 0f
            return Outline.Rounded(RoundRect(0f, margin, size.width, size.height - margin, CornerRadius(corner)))
        }
    }
}
