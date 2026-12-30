package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.GRID_COLUMNS
import kotlin.math.max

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

internal fun UnfoldSizes.underPhoto(own: Boolean): Float = if (own) actions else inset

private const val MOST_LINES = 3

internal fun thumbLines(posts: Int): Int = ((posts + GRID_COLUMNS - 1) / GRID_COLUMNS).coerceIn(1, MOST_LINES)

/** A line holds as many thumbnails as the card has tile columns; past [MOST_LINES] the lines grow sideways and scroll. */
internal fun thumbColumns(posts: Int): Int = if (thumbLines(posts) == 1) posts.coerceAtLeast(1) else maxOf(GRID_COLUMNS, (posts + MOST_LINES - 1) / MOST_LINES)

internal fun UnfoldSizes.stripHeight(posts: Int): Float = thumbLines(posts) * (cellHeight + cellGap) - cellGap

internal fun UnfoldSizes.rowRoom(posts: Int): Float = if (posts > 1) stripHeight(posts) + gap else 0f

/** The heights the thumbnail [row] with its gap and the [post] take. */
internal data class UnfoldRoom(val row: Float, val post: Float)

/** [left] is how much of the heights drawn before a post came or went, [from], still shows. */
internal class UnfoldSettling(val from: UnfoldRoom, val left: Float)

/**
 * The opened part of a card, in the card's coordinates. [foot] is under the first tile row, [under] is what the card keeps
 * under the photo out of [postLimit].
 */
internal class Unfold(
    private val width: Float,
    private val foot: Float,
    private val posts: List<UnfoldPost>,
    private val postLimit: Float,
    private val sizes: UnfoldSizes,
    private val under: Float = 0f,
    private val settling: UnfoldSettling? = null,
) {
    private val photoWidth = sizes.photoWidth(width)

    val row: Rect? = if (posts.size > 1) Rect(0f, foot, width, foot + sizes.stripHeight(posts.size)) else null

    private val rowTaken = settled(sizes.rowRoom(posts.size)) { it.row }

    private val postTop: Float = foot + rowTaken

    fun taken(pages: Map<Int, Float>) = UnfoldRoom(rowTaken, height(pages))

    fun photo(pages: Map<Int, Float>): Rect = Rect(sizes.inset, postTop, sizes.inset + photoWidth, postTop + height(pages))

    /** Where the picture of [post] stands while its page rests, in the coordinates of [photo]. */
    fun picture(post: Int): Rect = photo(mapOf(post to 1f)).let { it.translate(-it.left, -it.top) }

    /** [picture] of [post] centred on the photo of [pages] and grown until it leaves no card under or over it. */
    fun covering(post: Int, pages: Map<Int, Float>): Rect {
        val rest = picture(post)
        if (rest.height <= 0f) return rest
        val frame = photo(pages).size
        val scale = max(1f, frame.height / rest.height)
        val grown = rest.size * scale
        return Rect(Offset((frame.width - grown.width) / 2, (frame.height - grown.height) / 2), grown)
    }

    fun actions(pages: Map<Int, Float>): Rect = photo(pages).bottom.let { Rect(0f, it, width, it + under) }

    fun bottom(pages: Map<Int, Float>): Float = actions(pages).bottom

    private fun height(pages: Map<Int, Float>): Float {
        val natural = pages.entries.sumOf { (page, share) -> (postHeight(page) * share).toDouble() } / pages.values.sum().coerceAtLeast(Float.MIN_VALUE)
        return settled(natural.toFloat()) { it.post }.coerceAtLeast(0f)
    }

    private fun postHeight(page: Int): Float = posts.getOrNull(page.coerceAtMost(posts.lastIndex))?.height(photoWidth)?.coerceAtMost(postLimit - under) ?: 0f

    private inline fun settled(natural: Float, from: (UnfoldRoom) -> Float): Float =
        if (settling == null) natural else lerp(natural, from(settling.from), settling.left)
}
