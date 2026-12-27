package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.util.lerp

/**
 * All in pixels. [cell] is a thumbnail in a scrolling row, [gap] parts the row from the photo, [edge] is the list's bottom
 * margin, [controls] is the height of the bar under a clip.
 */
class UnfoldSizes(
    val cell: Float,
    val cellHeight: Float,
    val cellGap: Float,
    val gap: Float,
    val inset: Float,
    val arrow: Float,
    val edge: Float,
    val minPhoto: Float,
    val controls: Float,
)

/** [bar] is what the post keeps under its picture for the playback controls, 0 for a photo. */
class UnfoldPost(aspect: Float, val bar: Float = 0f) {
    private val aspect = if (aspect > 0f && aspect.isFinite()) aspect else 1f

    internal fun height(width: Float): Float = width / aspect + bar
}

fun tallestPost(width: Float, posts: List<UnfoldPost>): Float = posts.maxOfOrNull { it.height(width) } ?: 0f

internal fun UnfoldSizes.postRoom(room: Float, posts: Int): Float = if (posts > 1) room - cellHeight - gap else room

/** The opened part of a card, in the card's coordinates. [foot] is under the first tile row, [room] is the closed card's height below it. */
internal class Unfold(
    private val width: Float,
    private val foot: Float,
    private val posts: List<UnfoldPost>,
    postLimit: Float,
    private val sizes: UnfoldSizes,
    room: Float = 0f,
) {
    private val heights = posts.map { post ->
        val whole = post.height(width).coerceAtLeast(sizes.postRoom(room, posts.size)).coerceAtMost(postLimit)
        (whole - post.bar).coerceAtLeast(0f)
    }

    val row: Rect? = if (posts.size > 1) Rect(0f, foot, width, foot + sizes.cellHeight) else null

    fun photo(position: Float): Rect {
        val top = row?.let { it.bottom + sizes.gap } ?: foot
        return Rect(0f, top, width, top + between(position) { heights[it] })
    }

    fun bottom(position: Float): Float = photo(position).bottom + between(position) { posts[it].bar }

    fun controls(position: Float): Rect {
        val top = photo(position).bottom
        return Rect(0f, top, width, top + sizes.controls)
    }

    private inline fun between(position: Float, value: (Int) -> Float): Float {
        if (posts.isEmpty()) return 0f
        val at = position.coerceIn(0f, posts.lastIndex.toFloat())
        val from = at.toInt()
        return lerp(value(from), value((from + 1).coerceAtMost(posts.lastIndex)), at - from)
    }
}
