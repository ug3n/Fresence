package app.fresence.card.media

import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

internal data class PreviewSizes(val slim: Float, val wide: Float, val gap: Float) {
    val fingerWayPerPost: Float get() = slim + gap
}

internal data class PreviewCell(val at: Int, val left: Float, val right: Float, val weight: Float) {
    val width: Float get() = right - left
    val centre: Float get() = (left + right) / 2
}

internal fun previewCells(count: Int, room: Float, position: Float, sizes: PreviewSizes, opened: (Int) -> Float = { sizes.wide }): List<PreviewCell> =
    previewCells(sharesAt(position, count), room, sizes, opened)

internal fun sharesAt(position: Float, count: Int): List<Float> = pagesAt(position, count).let { pages -> List(count) { pages[it] ?: 0f } }

internal fun previewCells(shares: List<Float>, room: Float, sizes: PreviewSizes, opened: (Int) -> Float = { sizes.wide }): List<PreviewCell> =
    laidCells(shares, room, sizes, opened).onScreen(room)

internal fun List<PreviewCell>.onScreen(room: Float): List<PreviewCell> = filter { it.right > 0f && it.left < room }

/** [shares] of the posts add up to 1: two posts far apart both stand open while one gives way to the other. */
internal fun laidCells(shares: List<Float>, room: Float, sizes: PreviewSizes, opened: (Int) -> Float): List<PreviewCell> {
    if (shares.isEmpty() || room <= 0f) return emptyList()
    var end = 0f
    val row = shares.mapIndexed { post, share ->
        val left = end
        val right = left + lerp(sizes.slim, opened(post), share)
        end = right + sizes.gap
        PreviewCell(post, left, right, share)
    }
    val whole = row.last().right
    val middle = row.fold(0f) { sum, cell -> sum + cell.centre * cell.weight }
    val shift = if (whole <= room) (room - whole) / 2 else (room / 2 - middle).coerceIn(room - whole, 0f)
    return row.map { it.copy(left = it.left + shift, right = it.right + shift) }
}

internal fun PreviewCell.squeezed(room: Float): PreviewCell = copy(left = left.coerceAtLeast(0f), right = right.coerceAtMost(room))

internal fun scrubbedTo(from: Float, dragged: Float, count: Int, sizes: PreviewSizes): Float =
    (from - dragged / sizes.fingerWayPerPost).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())

internal fun scrubbedPost(position: Float, count: Int): Int = position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))
