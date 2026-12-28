package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * All in pixels. [cell] is a thumbnail in a scrolling row, [gap] parts the row from the photo, [inset] is what the photo and
 * the thumbnails keep from the card's sides, [edge] is the list's bottom margin, [actions] is the height of the row under an
 * own post.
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
    val actions: Float,
)

class UnfoldPost(aspect: Float) {
    private val aspect = if (aspect > 0f && aspect.isFinite()) aspect else 1f

    internal fun height(width: Float): Float = width / aspect
}

fun tallestPost(width: Float, posts: List<UnfoldPost>): Float = posts.maxOfOrNull { it.height(width) } ?: 0f

internal fun UnfoldSizes.photoWidth(card: Float): Float = (card - 2 * inset).coerceAtLeast(0f)

internal fun UnfoldSizes.postRoom(room: Float, posts: Int): Float = if (posts > 1) room - cellHeight - gap else room

internal fun UnfoldSizes.underPhoto(own: Boolean): Float = if (own) actions else inset

internal fun UnfoldSizes.rowRoom(posts: Int): Float = if (posts > 1) cellHeight + gap else 0f

/** The heights the thumbnail [row] with its gap and the [post] take. */
internal data class UnfoldRoom(val row: Float, val post: Float)

/** [left] is how much of the heights drawn before a post came or went, [from], still shows. */
internal class UnfoldSettling(val from: UnfoldRoom, val left: Float)

/**
 * Flips crossfade in place. [away] and [headingAway] are how many pages a picture's page and the heading one stand from the
 * pager position. The picture nearer to the heading fades over the other, which stays opaque so no card shows through. The
 * heading picture is drawn twice, its still under its media, so each takes the root for the two to add up to the fade.
 */
internal fun fadeAlpha(away: Float, headingAway: Float): Float {
    val distance = abs(away)
    return when {
        distance >= 1f -> 0f
        away * headingAway < 0f -> 1f
        away == headingAway -> 1f - sqrt(distance)
        else -> 1f - distance
    }
}

/**
 * The opened part of a card, in the card's coordinates. [foot] is under the first tile row, [room] is the closed card's height
 * below it, [under] is what the card keeps under the photo out of [room] and [postLimit].
 */
internal class Unfold(
    private val width: Float,
    private val foot: Float,
    private val posts: List<UnfoldPost>,
    private val postLimit: Float,
    private val sizes: UnfoldSizes,
    private val room: Float = 0f,
    private val under: Float = 0f,
    private val settling: UnfoldSettling? = null,
) {
    private val photoWidth = sizes.photoWidth(width)

    val row: Rect? = if (posts.size > 1) Rect(0f, foot, width, foot + sizes.cellHeight) else null

    private val rowTaken = settled(sizes.rowRoom(posts.size)) { it.row }

    private val postTop: Float = foot + rowTaken

    fun taken(position: Float) = UnfoldRoom(rowTaken, height(position))

    fun photo(position: Float): Rect = Rect(sizes.inset, postTop, sizes.inset + photoWidth, postTop + height(position))

    /** Where the picture of [post] stands while its page rests, in the coordinates of [photo]. */
    fun picture(post: Int): Rect = photo(post.toFloat()).let { it.translate(-it.left, -it.top) }

    /** [picture] of [post] centred on the photo at [position] and grown until it leaves no card under or over it. */
    fun covering(post: Int, position: Float): Rect {
        val rest = picture(post)
        if (rest.height <= 0f) return rest
        val frame = photo(position).size
        val scale = max(1f, frame.height / rest.height)
        val grown = rest.size * scale
        return Rect(Offset((frame.width - grown.width) / 2, (frame.height - grown.height) / 2), grown)
    }

    fun actions(position: Float): Rect = photo(position).bottom.let { Rect(0f, it, width, it + under) }

    /** The card never gets shorter than it stands closed. */
    fun bottom(position: Float): Float = maxOf(actions(position).bottom, foot + room)

    private fun height(position: Float): Float {
        val natural = between(position) { posts[it].height(photoWidth).coerceAtMost(postLimit - under) }
        return settled(natural) { it.post }.coerceAtLeast(0f)
    }

    private inline fun settled(natural: Float, from: (UnfoldRoom) -> Float): Float =
        if (settling == null) natural else lerp(natural, from(settling.from), settling.left)

    private inline fun between(position: Float, value: (Int) -> Float): Float {
        if (posts.isEmpty()) return 0f
        val at = position.coerceIn(0f, posts.lastIndex.toFloat())
        val from = at.toInt()
        return lerp(value(from), value((from + 1).coerceAtMost(posts.lastIndex)), at - from)
    }
}
