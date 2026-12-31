package app.fresence.card.media.unfold

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.floor
import kotlin.math.roundToInt

private const val ARROW_SHIFT = 3
private const val ROUNDING = 0.01f

internal class Ends(val back: Boolean, val ahead: Boolean)

/** The thumbnails: x in the card's coordinates, y from the row's top. */
internal class ThumbRow(private val count: Int, private val width: Float, private val sizes: UnfoldSizes) {
    private val step = sizes.cell + sizes.cellGap

    private val lineStep = sizes.cellHeight + sizes.cellGap
    private val lines = thumbLines(count)
    private val columns = thumbColumns(count)

    val height: Float = sizes.stripHeight(count)

    /** Half a pixel in the columns and lines of [place]. */
    val restThreshold = Offset(Offset.VisibilityThreshold.x / step, Offset.VisibilityThreshold.y / lineStep)

    val maxScroll: Float = (2 * sizes.inset + columns * step - sizes.cellGap - width).coerceAtLeast(0f)

    private val arrowZone = sizes.arrow + sizes.cellGap

    private val wholeCells = floor((width - 2 * sizes.inset + sizes.cellGap) / step + ROUNDING).toInt().coerceAtLeast(1)
    private val centringMargin = (width - wholeCells * step + sizes.cellGap) / 2
    private val lastFirst = (columns - wholeCells).coerceAtLeast(0)

    /** Column and line of the thumbnail [at]. */
    fun place(at: Int): Offset = Offset((at % columns).toFloat(), (at / columns).toFloat())

    fun spot(place: Offset): Offset = cell(0, 0f).center + Offset(place.x * step, place.y * lineStep)

    fun cell(at: Int, scroll: Float): Rect =
        Rect(Offset(sizes.inset + (at % columns) * step - scroll, (at / columns) * lineStep), Size(sizes.cell, sizes.cellHeight))

    fun travelling(at: Int, scroll: Float, face: Rect?, p: Float): Rect = cell(at, scroll).let { if (face == null) it else lerp(face, it, p) }

    /** Where [at] stands among the thumbnails, in columns and lines: whole numbers over the middle of one. */
    fun along(at: Offset, scroll: Float): Offset {
        val line = ((at.y - sizes.cellHeight / 2) / lineStep).coerceIn(0f, (lines - 1).toFloat())
        val short = (count - 1 - (lines - 1) * columns).coerceAtLeast(0)
        val last = lerp((columns - 1).toFloat(), short.toFloat(), (line - (lines - 2)).coerceIn(0f, 1f))
        return Offset(((at.x + scroll - sizes.inset - sizes.cell / 2) / step).coerceIn(0f, last), line)
    }

    fun under(at: Offset, scroll: Float): Int? {
        val x = at.x
        val line = floor((at.y + sizes.cellGap / 2) / lineStep).toInt()
        val ends = more(scroll)
        val from = if (ends.back) arrowZone else 0f
        val to = if (ends.ahead) width - arrowZone else width
        if (x < from || x > to) return null
        val column = floor((x + scroll - sizes.inset + sizes.cellGap / 2) / step).toInt()
        return (line * columns + column).takeIf { line in 0 until lines && column in 0 until columns && it < count }
    }

    fun keepsInView(at: Int, scroll: Float): Float {
        val column = at % columns
        val least = stop(column - (wholeCells - 2).coerceAtLeast(0))
        return scroll.coerceIn(least, stop(column - 1).coerceAtLeast(least))
    }

    fun shifted(presses: Int, scroll: Float): Float {
        val first = if (scroll >= maxScroll) lastFirst else ((scroll + centringMargin - sizes.inset) / step).roundToInt()
        return stop(first.coerceIn(0, lastFirst) + presses * ARROW_SHIFT)
    }

    fun more(scroll: Float): Ends = Ends(back = scroll > 1f, ahead = scroll < maxScroll - 1f)

    private fun stop(first: Int) = (sizes.inset + first.coerceIn(0, lastFirst) * step - centringMargin).coerceIn(0f, maxScroll)
}
