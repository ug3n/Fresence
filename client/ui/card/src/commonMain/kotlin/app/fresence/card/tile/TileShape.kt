package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.media.morphsInFlight
import app.fresence.media.SlotShape
import fresence.content.v1.TileShape
import kotlin.math.abs
import kotlin.math.sqrt

private val MinInset = 10.dp
private val MaxInset = 16.dp
private const val INSET_FRACTION = 0.14f
private const val SHAPED_MARGIN_FRACTION = 0.2f
private const val CURVE_SAMPLES = 16

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
val TileShape.polygon: RoundedPolygon?
    get() = when (this) {
        TileShape.TILE_SHAPE_COOKIE -> MaterialShapes.Cookie9Sided
        TileShape.TILE_SHAPE_CLOVER -> MaterialShapes.Clover4Leaf
        TileShape.TILE_SHAPE_HEART -> MaterialShapes.Heart
        else -> null
    }

fun TileShape.wholeOutline(): Shape = polygon?.let(::PolygonShape) ?: outline()

fun TileShape.outline(): Shape = PolygonOutlines[this] ?: if (this == TileShape.TILE_SHAPE_CIRCLE) CircleShape else RoundedTile

fun TileShape.slot(): SlotShape = TileSlots.getValue(this)

private val TileSlots: Map<TileShape, SlotShape> by lazy {
    TileShape.entries.associateWith { shape ->
        when (shape) {
            TileShape.TILE_SHAPE_ROUNDED -> SlotShape.rounded(RoundedTileRadius)
            else -> SlotShape.of(shape.outline(), RoundedTileRadius, shape.morphsInFlight)
        }
    }
}

private val PolygonOutlines: Map<TileShape, Shape> by lazy {
    TileShape.entries.mapNotNull { shape ->
        shape.polygon?.let { PolygonShape(it) }?.let { whole -> shape to if (shape == TileShape.TILE_SHAPE_HEART) SplitShape(whole, HeartGap) else whole }
    }.toMap()
}

// Builds the same path as material3's RoundedPolygon.toShape(), which is composable and remembered per call site.
internal class PolygonShape(polygon: RoundedPolygon) : Shape {
    private val unit = Path().apply {
        polygon.cubics.forEachIndexed { index, cubic ->
            if (index == 0) moveTo(cubic.anchor0X, cubic.anchor0Y)
            cubicTo(cubic.control0X, cubic.control0Y, cubic.control1X, cubic.control1Y, cubic.anchor1X, cubic.anchor1Y)
        }
        close()
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path().apply {
            addPath(unit)
            transform(Matrix().apply { scale(size.width, size.height) })
            translate(size.center - getBounds().center)
        }
        return Outline.Generic(path)
    }
}

private class SplitShape(private val whole: Shape, private val gap: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val shape = Path().apply { addOutline(whole.createOutline(size, layoutDirection, density)) }
        val half = with(density) { gap.toPx() } / 2
        val seam = Path().apply { addRect(Rect(size.width / 2 - half, 0f, size.width / 2 + half, size.height)) }
        return Outline.Generic(Path.combine(PathOperation.Difference, shape, seam))
    }
}

private val HeartGap = 6.dp
private val DashedStroke = 1.5.dp
private val DashOn = 6.dp
private val DashOff = 4.dp

fun Modifier.dashedOutline(shape: TileShape, color: Color): Modifier = drawBehind {
    val stroke = DashedStroke.toPx()
    val outline = shape.outline().createOutline(Size(size.width - stroke, size.height - stroke), layoutDirection, this)
    val path = Path().apply {
        addOutline(outline)
        translate(Offset(stroke / 2, stroke / 2))
    }
    drawPath(path, color, style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx()))))
}

val LocalTileShape = staticCompositionLocalOf { TileShape.TILE_SHAPE_ROUNDED }

@Composable
fun BoxWithConstraintsScope.inset(): Dp = tileInset(maxWidth, maxHeight, LocalTileShape.current)

fun tileInset(width: Dp, height: Dp, shape: TileShape): Dp {
    val side = min(width, height)
    val base = (side * INSET_FRACTION).coerceIn(MinInset, MaxInset)
    val margin = base * SHAPED_MARGIN_FRACTION
    val edge = ContentHalfSides[shape]?.let { side * (0.5f - it) + margin }
        ?: arcInset(if (shape == TileShape.TILE_SHAPE_CIRCLE) side / 2 else RoundedTileRadius, margin)
    return max(base, edge)
}

private fun arcInset(radius: Dp, margin: Dp): Dp = radius - (radius - margin) / sqrt(2f)

private val ContentHalfSides: Map<TileShape, Float> by lazy {
    TileShape.entries.mapNotNull { shape -> shape.polygon?.let { shape to it.contentHalfSide() } }.toMap()
}

private fun RoundedPolygon.contentHalfSide(): Float {
    val bounds = calculateBounds()
    val cx = (bounds[0] + bounds[2]) / 2
    val cy = (bounds[1] + bounds[3]) / 2
    return cubics.minOf { c ->
        (0..CURVE_SAMPLES).minOf { i ->
            val t = i.toFloat() / CURVE_SAMPLES
            val u = 1 - t
            val x = u * u * u * c.anchor0X + 3 * u * u * t * c.control0X + 3 * u * t * t * c.control1X + t * t * t * c.anchor1X
            val y = u * u * u * c.anchor0Y + 3 * u * u * t * c.control0Y + 3 * u * t * t * c.control1Y + t * t * t * c.anchor1Y
            maxOf(abs(x - cx), abs(y - cy))
        }
    } / (bounds[2] - bounds[0])
}
