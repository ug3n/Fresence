package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import app.fresence.model.GridPoint
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import app.fresence.model.unpackStrokes
import fresence.content.v1.StickerItem
import kotlin.math.roundToInt

private const val TEXT_ASPECT = 0.5f
internal const val ERASER_REACH = 30

internal fun StickerItem.erasedAt(at: GridPoint): StickerItem? {
    val text = text
    if (text != null) {
        val wide = text.text.length * text.size * TEXT_ASPECT
        val hit = at.x in text.x - ERASER_REACH..(text.x + wide.roundToInt() + ERASER_REACH) &&
            at.y in text.y - ERASER_REACH..(text.y + text.size + ERASER_REACH)
        return if (hit) null else this
    }
    val strokes = strokes?.let(::unpackStrokes) ?: return this
    val kept = strokes.filterNot { it.crosses(at) }
    return when {
        kept.size == strokes.size -> this
        kept.isEmpty() -> null
        else -> copy(strokes = packStrokes(kept))
    }
}

private fun Stroke.crosses(at: GridPoint): Boolean {
    val reach = ERASER_REACH + width / 2f
    val p = Offset(at.x.toFloat(), at.y.toFloat())
    val corners = points.map { Offset(it.x.toFloat(), it.y.toFloat()) }
    if (corners.size == 1) return (corners[0] - p).getDistance() <= reach
    return corners.zipWithNext().any { (a, b) -> distanceToSegment(p, a, b) <= reach }
}

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val length = ab.x * ab.x + ab.y * ab.y
    if (length == 0f) return (p - a).getDistance()
    val t = (((p - a).x * ab.x + (p - a).y * ab.y) / length).coerceIn(0f, 1f)
    return (p - (a + ab * t)).getDistance()
}
