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

internal fun UnfoldSizes.actionsHeight(own: Boolean): Float = if (own) controls else 0f

internal fun UnfoldSizes.rowRoom(posts: Int): Float = if (posts > 1) cellHeight + gap else 0f

/** The heights the thumbnail [row] with its gap and the [post] take. */
internal data class UnfoldRoom(val row: Float, val post: Float) {
    operator fun plus(other: UnfoldRoom) = UnfoldRoom(row + other.row, post + other.post)

    operator fun minus(other: UnfoldRoom) = UnfoldRoom(row - other.row, post - other.post)

    operator fun times(part: Float) = UnfoldRoom(row * part, post * part)

    companion object {
        val None = UnfoldRoom(0f, 0f)
    }
}

/**
 * The opened part of a card, in the card's coordinates. [foot] is under the first tile row, [room] is the closed card's height
 * below it, [actionsHeight] is what the row of actions takes under an own post out of [room] and [postLimit], [settling] is what
 * is left of the difference to the posts shown before one came or went.
 */
internal class Unfold(
    private val width: Float,
    private val foot: Float,
    private val posts: List<UnfoldPost>,
    postLimit: Float,
    private val sizes: UnfoldSizes,
    room: Float = 0f,
    actionsHeight: Float = 0f,
    settling: UnfoldRoom = UnfoldRoom.None,
) {
    private val settledHeight = tallestPost(width, posts).coerceAtLeast(sizes.postRoom(room, posts.size) - actionsHeight)
        .coerceAtMost(postLimit - actionsHeight)
    private val height = (settledHeight + settling.post).coerceAtLeast(0f)

    val row: Rect? = if (posts.size > 1) Rect(0f, foot, width, foot + sizes.cellHeight) else null

    private val postTop: Float = foot + sizes.rowRoom(posts.size) + settling.row

    fun photo(position: Float): Rect = Rect(0f, postTop, width, postTop + (height - controlsShown(position)).coerceAtLeast(0f))

    /** Where the picture of [post] stands while its page rests, in the coordinates of [photo]. */
    fun picture(post: Int): Rect = photo(post.toFloat()).let { it.translate(-it.left, -it.top) }

    val clipPicture: Rect = Rect(0f, 0f, width, (height - sizes.controls).coerceAtLeast(0f))

    private val postBottom: Float = postTop + height

    val controls: Rect = Rect(0f, postBottom - sizes.controls, width, postBottom)

    val actions: Rect = Rect(0f, postBottom, width, postBottom + actionsHeight)

    val bottom: Float = actions.bottom

    fun controlsShown(position: Float): Float = between(position) { posts[it].bar }

    private inline fun between(position: Float, value: (Int) -> Float): Float {
        if (posts.isEmpty()) return 0f
        val at = position.coerceIn(0f, posts.lastIndex.toFloat())
        val from = at.toInt()
        return lerp(value(from), value((from + 1).coerceAtMost(posts.lastIndex)), at - from)
    }
}
