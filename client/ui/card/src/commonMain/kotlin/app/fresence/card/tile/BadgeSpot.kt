package app.fresence.card.tile

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import fresence.content.v1.TileShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class BadgeCorner(val alignment: Alignment) {
    TOP_END(Alignment.TopEnd),
    BOTTOM_END(Alignment.BottomEnd),
    TOP_START(Alignment.TopStart),
    BOTTOM_START(Alignment.BottomStart),
}

class BadgeSpot(val corner: BadgeCorner, val inset: Dp)

val ExpiryBadgeSize = DpSize(76.dp, 22.dp)
private val CornerBadgeInset = 3.dp
internal val NarrowTileWidth = 100.dp
private val OutlineMargin = 2.dp
private val InsetStep = 1.dp
private const val CURVE_SAMPLES = 12
private const val CIRCLE_SAMPLES = 48

fun badgeSpot(width: Dp, height: Dp, shape: TileShape, badge: DpSize = ExpiryBadgeSize): BadgeSpot {
    val outline = Outlines[shape] ?: return BadgeSpot(BadgeCorner.TOP_END, CornerBadgeInset)
    var best = BadgeSpot(BadgeCorner.TOP_END, tileInset(width, height, shape))
    for (corner in BadgeCorner.entries) {
        var inset = CornerBadgeInset
        while (inset < best.inset) {
            if (fits(outline, width, height, corner, inset, badge)) {
                best = BadgeSpot(corner, inset)
                break
            }
            inset += InsetStep
        }
    }
    return best
}

fun contentBadgeSpot(width: Dp, height: Dp, shape: TileShape, badge: DpSize): BadgeSpot {
    val onContentGrid = shape == TileShape.TILE_SHAPE_ROUNDED && width >= NarrowTileWidth
    return if (onContentGrid) BadgeSpot(BadgeCorner.TOP_END, tileInset(width, height, shape)) else badgeSpot(width, height, shape, badge)
}

private fun fits(outline: List<Offset>, width: Dp, height: Dp, corner: BadgeCorner, inset: Dp, badge: DpSize): Boolean {
    val atEnd = corner == BadgeCorner.TOP_END || corner == BadgeCorner.BOTTOM_END
    val atTop = corner == BadgeCorner.TOP_END || corner == BadgeCorner.TOP_START
    val left = (if (atEnd) width - inset - badge.width else inset) - OutlineMargin
    val top = (if (atTop) inset else height - inset - badge.height) - OutlineMargin
    val right = left + badge.width + OutlineMargin * 2
    val bottom = top + badge.height + OutlineMargin * 2
    val midX = (left + right) / 2
    val midY = (top + bottom) / 2
    return listOf(left to top, midX to top, right to top, right to midY, right to bottom, midX to bottom, left to bottom, left to midY)
        .all { (x, y) -> contains(outline, Offset(x / width, y / height)) }
}

private fun contains(outline: List<Offset>, p: Offset): Boolean {
    var inside = false
    var prev = outline.last()
    for (cur in outline) {
        if ((cur.y > p.y) != (prev.y > p.y) && p.x < (prev.x - cur.x) * (p.y - cur.y) / (prev.y - cur.y) + cur.x) inside = !inside
        prev = cur
    }
    return inside
}

private val Outlines: Map<TileShape, List<Offset>> by lazy {
    val shaped = TileShape.entries.mapNotNull { shape -> shape.polygon?.let { shape to it.outline() } }.toMap()
    shaped + (TileShape.TILE_SHAPE_CIRCLE to circleOutline())
}

private fun androidx.graphics.shapes.RoundedPolygon.outline(): List<Offset> {
    val bounds = calculateBounds()
    val w = bounds[2] - bounds[0]
    val h = bounds[3] - bounds[1]
    return cubics.flatMap { c ->
        (0 until CURVE_SAMPLES).map { i ->
            val t = i.toFloat() / CURVE_SAMPLES
            val u = 1 - t
            val x = u * u * u * c.anchor0X + 3 * u * u * t * c.control0X + 3 * u * t * t * c.control1X + t * t * t * c.anchor1X
            val y = u * u * u * c.anchor0Y + 3 * u * u * t * c.control0Y + 3 * u * t * t * c.control1Y + t * t * t * c.anchor1Y
            Offset((x - bounds[0]) / w, (y - bounds[1]) / h)
        }
    }
}

private fun circleOutline(): List<Offset> = List(CIRCLE_SAMPLES) { i ->
    val angle = 2 * PI * i / CIRCLE_SAMPLES
    Offset(0.5f + 0.5f * cos(angle).toFloat(), 0.5f + 0.5f * sin(angle).toFloat())
}
