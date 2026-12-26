package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.util.lerp

/** All in pixels. [cell] is a thumbnail in a scrolling row, [gap] parts the row from the photo, [edge] is the list's bottom margin. */
class UnfoldSizes(
    val cell: Float,
    val cellHeight: Float,
    val cellGap: Float,
    val gap: Float,
    val inset: Float,
    val arrow: Float,
    val edge: Float,
    val minPhoto: Float,
)

private fun uncroppedHeight(width: Float, aspect: Float) = width / if (aspect > 0f && aspect.isFinite()) aspect else 1f

fun tallestPhoto(width: Float, aspects: List<Float>): Float = aspects.maxOfOrNull { uncroppedHeight(width, it) } ?: 0f

/** The opened part of a card, in the card's coordinates. [foot] is where the pill stood. */
internal class Unfold(private val width: Float, private val foot: Float, aspects: List<Float>, photoLimit: Float, private val sizes: UnfoldSizes) {
    private val heights = aspects.map { uncroppedHeight(width, it).coerceAtMost(photoLimit) }

    val row: Rect? = if (aspects.size > 1) Rect(0f, foot, width, foot + sizes.cellHeight) else null

    fun photo(position: Float): Rect {
        val top = row?.let { it.bottom + sizes.gap } ?: foot
        return Rect(0f, top, width, top + height(position))
    }

    fun extra(position: Float, p: Float, closedHeight: Float): Float = (photo(position).bottom - closedHeight).coerceAtLeast(0f) * p

    private fun height(position: Float): Float {
        if (heights.isEmpty()) return 0f
        val at = position.coerceIn(0f, heights.lastIndex.toFloat())
        val from = at.toInt()
        return lerp(heights[from], heights[(from + 1).coerceAtMost(heights.lastIndex)], at - from)
    }
}
