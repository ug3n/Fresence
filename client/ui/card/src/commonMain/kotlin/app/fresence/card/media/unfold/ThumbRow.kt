package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import kotlin.math.floor
import kotlin.math.roundToInt

private const val EVEN_UP_TO = 4
private const val ARROW_SHIFT = 3

internal class Ends(val back: Boolean, val ahead: Boolean)

/** The thumbnails: x in the card's coordinates, y from the row's top. */
internal class ThumbRow(private val count: Int, private val width: Float, private val sizes: UnfoldSizes) {
    val even: Boolean = count <= EVEN_UP_TO

    private val cellWidth = if (even) (width - 2 * sizes.inset - sizes.cellGap * (count - 1)) / count else sizes.cell
    private val step = cellWidth + sizes.cellGap

    val maxScroll: Float = if (even) 0f else (2 * sizes.inset + count * step - sizes.cellGap - width).coerceAtLeast(0f)

    private val arrowZone = sizes.arrow + sizes.cellGap

    private val wholeCells = floor((width - 2 * arrowZone + sizes.cellGap) / step).toInt().coerceAtLeast(1)
    private val centringMargin = (width - wholeCells * step + sizes.cellGap) / 2
    private val lastFirst = (count - wholeCells).coerceAtLeast(0)

    fun cell(at: Int, scroll: Float): Rect = Rect(Offset(sizes.inset + at * step - scroll, 0f), Size(cellWidth, sizes.cellHeight))

    fun travelling(at: Int, scroll: Float, face: Rect?, p: Float): Rect = cell(at, scroll).let { if (face == null) it else lerp(face, it, p) }

    fun under(x: Float, scroll: Float): Int? {
        val ends = more(scroll)
        val from = if (ends.back) arrowZone else 0f
        val to = if (ends.ahead) width - arrowZone else width
        if (x < from || x > to) return null
        return floor((x + scroll - sizes.inset + sizes.cellGap / 2) / step).toInt().takeIf { it in 0 until count }
    }

    fun keepsInView(at: Int, scroll: Float): Float {
        val least = stop(at - (wholeCells - 2).coerceAtLeast(0))
        return scroll.coerceIn(least, stop(at - 1).coerceAtLeast(least))
    }

    fun shifted(presses: Int, scroll: Float): Float {
        val first = if (scroll >= maxScroll) lastFirst else ((scroll + centringMargin - sizes.inset) / step).roundToInt()
        return stop(first.coerceIn(0, lastFirst) + presses * ARROW_SHIFT)
    }

    fun more(scroll: Float): Ends = Ends(back = scroll > 1f, ahead = scroll < maxScroll - 1f)

    private fun stop(first: Int) = (sizes.inset + first.coerceIn(0, lastFirst) * step - centringMargin).coerceIn(0f, maxScroll)
}
