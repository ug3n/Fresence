package app.fresence.card.media

import kotlin.math.floor
import kotlin.math.roundToInt

private const val LAPS = 64

// A pager that goes round runs over laps of the same items: a page is a lap and an index in it.
internal class PageLoop(private val size: Int, circular: Boolean = true) {
    private val turns = circular && size > 1

    val pages: Int = if (turns) size * LAPS else size

    fun index(page: Int): Int = if (turns) page.mod(size) else page

    fun lap(page: Int): Int = if (turns) page.floorDiv(size) else LAPS / 2

    fun page(lap: Int, index: Int): Int = if (turns) lap * size + index else index

    fun home(index: Int): Int = page(LAPS / 2, index)

    fun nearest(index: Int, position: Float): Int = if (turns) (position + wrapped(index - position)).roundToInt() else index

    /** [distance] taken the shortest way round, within half a turn of [middle]. */
    fun wrapped(distance: Float, middle: Float = 0f): Float = if (turns) distance - size * floor((distance - middle) / size + 0.5f) else distance
}
