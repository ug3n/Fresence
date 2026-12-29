package app.fresence.card.media

import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class PreviewSizes(val slim: Float, val wide: Float, val gap: Float) {
    val fingerWayPerPost: Float get() = slim + gap
}

internal data class PreviewCell(val at: Int, val left: Float, val right: Float, val weight: Float) {
    val width: Float get() = right - left
    val centre: Float get() = (left + right) / 2
}

internal fun previewCells(count: Int, room: Float, position: Float, sizes: PreviewSizes, opened: (Int) -> Float = { sizes.wide }): List<PreviewCell> {
    if (count == 0 || room <= 0f) return emptyList()
    val at = position.coerceIn(0f, (count - 1).toFloat())
    fun weight(post: Int) = (1f - abs(post - at)).coerceIn(0f, 1f)
    var end = 0f
    val row = List(count) { post ->
        val left = end
        val right = left + lerp(sizes.slim, opened(post), weight(post))
        end = right + sizes.gap
        PreviewCell(post, left, right, weight(post))
    }
    val whole = row.last().right
    val low = floor(at).toInt()
    val middle = lerp(row[low].centre, row[(low + 1).coerceAtMost(count - 1)].centre, at - low)
    val shift = if (whole <= room) (room - whole) / 2 else (room / 2 - middle).coerceIn(room - whole, 0f)
    return row.map { it.copy(left = it.left + shift, right = it.right + shift) }.filter { it.right > 0f && it.left < room }
}

internal fun PreviewCell.squeezed(room: Float): PreviewCell = copy(left = left.coerceAtLeast(0f), right = right.coerceAtMost(room))

internal fun scrubbedTo(from: Float, dragged: Float, count: Int, sizes: PreviewSizes): Float =
    (from - dragged / sizes.fingerWayPerPost).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())

internal fun scrubbedPost(position: Float, count: Int): Int = position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

internal fun List<PreviewCell>.postAt(x: Float): Int? = minByOrNull { maxOf(it.left - x, x - it.right, 0f) }?.at
