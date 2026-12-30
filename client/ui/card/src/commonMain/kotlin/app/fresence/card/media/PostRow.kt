package app.fresence.card.media

import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

private const val POSTS_SCROLLED_A_SECOND = 9f

internal data class PreviewSizes(val slim: Float, val wide: Float, val gap: Float) {
    val pitch: Float get() = slim + gap

    fun whole(count: Int): Float = count * pitch - gap + wide - slim

    /** A film of the [asked] width gives way to half of the preview beside it. */
    fun filmIn(room: RowRoom, count: Int, asked: Float): Float {
        val halfOfTheNextPreview = if (count > 1) gap + slim / 2 else 0f
        return minOf(asked, room.width - 2 * room.side - halfOfTheNextPreview).coerceAtLeast(wide)
    }
}

internal data class PreviewCell(val at: Int, val left: Float, val right: Float, val weight: Float) {
    val width: Float get() = right - left
    val centre: Float get() = (left + right) / 2
}

internal fun previewCells(count: Int, room: Float, position: Float, sizes: PreviewSizes, opened: (Int) -> Float = { sizes.wide }): List<PreviewCell> =
    previewCells(sharesAt(position, count), room, sizes, opened)

internal fun sharesAt(position: Float, count: Int): List<Float> = pagesAt(position, count).let { pages -> List(count) { pages[it] ?: 0f } }

internal fun previewCells(shares: List<Float>, room: Float, sizes: PreviewSizes, opened: (Int) -> Float = { sizes.wide }): List<PreviewCell> =
    laidCells(shares, sizes, opened) { it.leftAtRest(RowRoom(room)) }.onScreen(room)

internal data class RowPills(val closed: Float, val gap: Float)

internal data class RowSpan(val left: Float, val right: Float)

/** A panel of posts with [pad] on its ends between the friends beside its owner, who keep to the sides. */
internal data class RowRoom(val width: Float, val pad: Float = 0f, val pills: RowPills? = null) {
    val side: Float get() = pad + (pills?.run { closed + gap } ?: 0f)

    val previous: RowSpan? get() = pills?.run { RowSpan(0f, closed) }

    val next: RowSpan? get() = pills?.run { RowSpan(width - closed, width) }

    fun panel(row: List<PreviewCell>): RowSpan? =
        if (row.isEmpty()) null else RowSpan(row.first().left.coerceAtLeast(side) - pad, row.last().right.coerceAtMost(width - side) + pad)
}

internal fun PreviewCell.isIn(room: Float): Boolean = right > 0f && left < room

internal fun List<PreviewCell>.onScreen(room: Float): List<PreviewCell> = filter { it.isIn(room) }

/** [shares] of the posts add up to 1: two posts far apart both stand open while one gives way to the other. */
internal fun laidCells(shares: List<Float>, sizes: PreviewSizes, opened: (Int) -> Float, startsAt: (List<PreviewCell>) -> Float): List<PreviewCell> {
    if (shares.isEmpty()) return emptyList()
    var end = 0f
    val row = shares.mapIndexed { post, share ->
        val left = end
        val right = left + lerp(sizes.slim, opened(post), share)
        end = right + sizes.gap
        PreviewCell(post, left, right, share)
    }
    val start = startsAt(row)
    return row.map { it.copy(left = it.left + start, right = it.right + start) }
}

internal fun List<PreviewCell>.leftAtRest(room: RowRoom): Float {
    val start = first().left
    val posts = last().right - start
    val before = room.side
    val spare = room.width - posts - 2 * before
    if (spare >= 0f) return before + spare / 2
    val atEnd = before + spare
    val middle = fold(0f) { sum, cell -> sum + (cell.centre - start) * cell.weight }
    val centred = (room.width / 2 - middle).coerceIn(atEnd, before)
    return lerp(lerp(centred, atEnd, last().weight), before, first().weight)
}

internal fun scrubbedPost(position: Float, count: Int): Int = position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

internal fun List<PreviewCell>.positionUnder(x: Float, sizes: PreviewSizes): Float {
    val before = indexOfLast { it.centre <= x }
    if (before < 0) return (x - first().centre) / sizes.pitch
    if (before == lastIndex) return before + (x - last().centre) / sizes.pitch
    return before + (x - this[before].centre) / (this[before + 1].centre - this[before].centre)
}

internal fun List<PreviewCell>.xOf(position: Float, sizes: PreviewSizes): Float {
    val within = position.coerceIn(0f, lastIndex.toFloat())
    val before = within.toInt()
    val after = (before + 1).coerceAtMost(lastIndex)
    return lerp(this[before].centre, this[after].centre, within - before) + (position - within) * sizes.pitch
}

/** A finger on the row, which stands still from [left] on while the finger points at its previews. */
internal data class RowScrub(val finger: Float, val left: Float, val started: Float, val room: RowRoom, val sizes: PreviewSizes) {
    /** Linear in the finger: the weighted middle of the open previews moves by one pitch a post. */
    val position: Float get() = (finger - left - sizes.wide / 2) / sizes.pitch

    fun startOf(row: List<PreviewCell>): Float = finger - row.xOf(position, sizes)

    /** Only an edge the finger moved towards runs the row, so a grab of the last preview in sight does not lose it. */
    private val intoLeft: Float get() = if (finger < started) (1f - (finger - room.side) / sizes.pitch).coerceIn(0f, 1f) else 0f
    private val intoRight: Float get() = if (finger > started) (1f - (room.width - room.side - finger) / sizes.pitch).coerceIn(0f, 1f) else 0f

    fun runs(count: Int): Boolean = ran(1f, count).left != left

    fun ran(seconds: Float, count: Int): RowScrub {
        val way = POSTS_SCROLLED_A_SECOND * sizes.pitch * seconds
        val last = room.width - room.side - sizes.whole(count)
        return when {
            intoLeft > 0f && left < room.side -> copy(left = (left + intoLeft * way).coerceAtMost(room.side))
            intoRight > 0f && left > last -> copy(left = (left - intoRight * way).coerceAtLeast(last))
            else -> this
        }
    }

    companion object {
        fun on(row: List<PreviewCell>, finger: Float, room: RowRoom, sizes: PreviewSizes) =
            RowScrub(finger, finger - sizes.wide / 2 - row.positionUnder(finger, sizes) * sizes.pitch, finger, room, sizes)
    }
}
