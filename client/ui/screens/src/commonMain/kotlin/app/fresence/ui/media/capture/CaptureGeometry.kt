package app.fresence.ui.media.capture

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt

const val GRID_COLUMNS = 3
val ZoomSlop = 40.dp
private val ZoomDoubling = 64.dp

private val ScreenEdge = 8.dp
private val CardBottomEdge = 16.dp
private val Inset = 12.dp
private val Gap = 8.dp
private val LargestFrame = 456.dp
private val UpperRow = 226.dp
private val ButtonRow = 112.dp
private val LeastUpperRow = 200.dp
private val LeastButtonRow = 88.dp
private const val FRAME_YIELDS_TO = 0.8f
private const val LENS_TOLERANCE = 0.001f
private val Undo = 48.dp
private val UndoAbove = 5.dp
private val UndoBelow = 7.dp
private const val FLASH_SHARE = 57f / 226f
private val LensEnd = 27.5.dp
private val ZoomEndsBelowFrame = 85.dp
private val RoomGap = 5.dp

class CaptureGeometry(
    screen: DpSize,
    safeTop: Dp = 0.dp,
    safeBottom: Dp = 0.dp,
    private val zoom: ClosedFloatingPointRange<Float> = 1f..1f,
    private val lenses: Int = 1,
) {
    val card: DpRect
    val frame: DpRect
    val controls: DpRect
    val sent: DpRect
    val undo: DpRect
    val flash: DpRect
    val lensColumn: DpRect
    val mode: DpRect
    val left: DpRect
    val shutter: DpRect
    val right: DpRect
    val strip: DpRect
    val roomsArea: DpRect
    val zoomDoubling: Dp

    init {
        val beside = screen.width > screen.height
        val bottom = screen.height - safeBottom.coerceAtLeast(CardBottomEdge)
        val tall = bottom - safeTop - ScreenEdge - Inset * 2
        val across = screen.width - (ScreenEdge + Inset) * 2
        val widest = (if (beside) (across - Gap) / 2 else across).coerceAtMost(LargestFrame)

        val full = UpperRow + Gap + ButtonRow
        val least = LeastUpperRow + Gap + LeastButtonRow
        val controlsHeight = (if (beside) tall else tall - Gap - widest * FRAME_YIELDS_TO).coerceIn(least, full)
        val frameSide = min(widest, if (beside) tall else tall - Gap - controlsHeight)
        val upper = UpperRow - (UpperRow - LeastUpperRow) * ((full - controlsHeight) / (full - least))
        val buttons = controlsHeight - Gap - upper

        val height = if (beside) controlsHeight.coerceAtLeast(frameSide) else frameSide + Gap + controlsHeight
        val width = if (beside) frameSide + Gap + widest else widest
        card = box((screen.width - width) / 2 - Inset, bottom - Inset * 2 - height, width + Inset * 2, height + Inset * 2)

        val x = card.right - Inset - widest
        val y = card.bottom - Inset - controlsHeight
        frame = box(if (beside) card.left + Inset else x + (widest - frameSide) / 2, card.top + Inset, frameSide, frameSide)
        controls = box(x, y, widest, controlsHeight)

        val side = floor((widest - Gap * 2).value / GRID_COLUMNS).dp
        val middle = widest - (side + Gap) * 2
        val middleX = x + side + Gap
        val rightX = middleX + middle + Gap
        val flashHeight = upper * FLASH_SHARE
        val sentHeight = upper - UndoAbove - Undo - UndoBelow - flashHeight
        sent = box(x, y, side, sentHeight)
        undo = box(x, sent.bottom + UndoAbove, side, Undo)
        flash = box(x, undo.bottom + UndoBelow, side, flashHeight)
        lensColumn = box(middleX, y, middle, upper)
        mode = box(rightX, y, side, upper)
        val buttonsY = y + upper + Gap
        left = box(x, buttonsY, side, buttons)
        shutter = box(middleX, buttonsY, middle, buttons)
        right = box(rightX, buttonsY, side, buttons)
        strip = box(x, y, widest, sentHeight)
        roomsArea = box(x, strip.bottom + Gap, widest, upper - sentHeight - Gap)

        val travel = (shutter.top + shutter.bottom) / 2 - (y - Gap + ZoomEndsBelowFrame)
        val doublings = log2(zoom.endInclusive / zoom.start)
        zoomDoubling = if (doublings <= 0f) ZoomDoubling else min(ZoomDoubling, (travel - ZoomSlop) / doublings)
    }

    fun lensStops(lenses: List<Float>): List<Float> = zoomStops(lenses, zoom.endInclusive)

    fun lensCenter(index: Int, stops: Int = lenses): Dp {
        val step = if (stops < 2) 0.dp else (lensColumn.height - LensEnd * 2) / (stops - 1)
        return lensColumn.bottom - LensEnd - step * index
    }

    fun lensPlace(lenses: List<Float>, zoom: Float): Dp {
        val stops = lensStops(lenses)
        if (stops.size < 2) return lensCenter(0, stops.size)
        val index = stops.indexOfLast { it <= zoom + LENS_TOLERANCE }.coerceIn(0, stops.lastIndex - 1)
        val climbed = (ln(zoom / stops[index]) / ln(stops[index + 1] / stops[index])).coerceIn(0f, 1f)
        val from = lensCenter(index, stops.size)
        return from - (from - lensCenter(index + 1, stops.size)) * climbed
    }

    fun stripCell(rank: Int): DpRect {
        val side = strip.height - Inset * 2
        return box(strip.left + Inset + (side + Gap) * rank, strip.top + Inset, side, side)
    }

    fun gridCell(rank: Int): DpRect {
        val width = (controls.width - Inset * 2 - Gap * (GRID_COLUMNS - 1)) / GRID_COLUMNS
        val height = (lensColumn.height - Inset * 2 - Gap) / 2
        return box(
            controls.left + Inset + (width + Gap) * (rank % GRID_COLUMNS),
            controls.top + Inset + (height + Gap) * (rank / GRID_COLUMNS),
            width,
            height,
        )
    }

    fun roomPill(index: Int): DpRect {
        val width = (roomsArea.width - Gap) / 2
        val height = (roomsArea.height - RoomGap) / 2
        return box(roomsArea.left + (width + Gap) * (index % 2), roomsArea.top + (height + RoomGap) * (index / 2), width, height)
    }
}

internal fun zoomStops(lenses: List<Float>, maxZoom: Float): List<Float> = if (tenths(maxZoom) > tenths(lenses.last())) lenses + maxZoom else lenses

private fun tenths(zoom: Float) = (zoom * 10).roundToInt()

private fun box(x: Dp, y: Dp, width: Dp, height: Dp) = DpRect(x, y, x + width, y + height)
