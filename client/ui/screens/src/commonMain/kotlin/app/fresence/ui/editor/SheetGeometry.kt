package app.fresence.ui.editor

import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

internal class SheetGeometry(
    private val area: Float,
    private val gridsHeight: Float,
    private val tile: Rect?,
    private val gap: Float,
    val anchors: SheetAnchors,
) {
    fun pan(settled: Float, scroll: Float, anchorOffset: Float, anchorPeek: Float): Float? = tile?.let {
        val lowest = it.bottom + gap - (area - settled)
        val gridsEndAtSheet = gridsHeight - scroll - (area - settled)
        val fromItsTop = it.top - gap
        val highest = minOf(fromItsTop, gridsEndAtSheet).coerceAtLeast(-scroll)
        val pan = if (lowest > fromItsTop) fromItsTop else anchorOffset.coerceIn(lowest, highest.coerceAtLeast(lowest))
        pan - anchorPeek
    }

    fun carry(height: Float, scroll: Float, shift: Float): Float = minOf(height, maxOf(anchors.open, area - (gridsHeight - scroll - shift)))

    fun peekRange(scroll: Float, pan: Float, height: Float, anchorPeek: Float): ClosedFloatingPointRange<Float> {
        val top = -(scroll + pan)
        return top..(gridsHeight - scroll - pan - (area - height)).coerceAtLeast(maxOf(top, anchorPeek))
    }
}

/** How far a list has to scroll for `top..bottom` of it to stand `gap` inside a window of `area`. */
internal fun scrollToShow(top: Float, bottom: Float, area: Float, gap: Float): Float = when {
    top < gap || bottom - top > area - 2 * gap -> top - gap
    bottom > area - gap -> bottom + gap - area
    else -> 0f
}

internal enum class SheetStop { Collapsed, Open, Tall, Carry, Raised }

private const val TALL_FRACTION = 0.7f

internal class SheetAnchors(
    private val area: Float,
    private val gridsHeight: Float,
    private val peekMin: Float,
    collapsed: Float,
    private val carry: Float? = null,
    private val fit: Float? = null,
    private val raised: Float? = null,
) {
    private val fullest = area * TALL_FRACTION
    val collapsed = maxOf(collapsed, area - gridsHeight).coerceAtMost(fullest)
    val open = (area - gridsHeight).coerceAtLeast(peekMin).coerceIn(this.collapsed, fullest)
    val tall = fit?.coerceIn(open, fullest) ?: fullest
    private val stops = SheetStop.entries.filter {
        (it != SheetStop.Carry || carry != null) && (it != SheetStop.Raised || raised != null) &&
            (it != SheetStop.Tall || tall > open + 1f && tall != raised?.coerceIn(this.collapsed, fullest))
    }

    fun height(stop: SheetStop): Float = when (stop) {
        SheetStop.Collapsed -> collapsed
        SheetStop.Open -> open
        SheetStop.Tall -> tall
        SheetStop.Carry -> carry?.coerceIn(collapsed, tall) ?: open
        SheetStop.Raised -> raised?.coerceIn(collapsed, fullest) ?: open
    }

    fun carrying(height: Float?, raised: Float? = null): SheetAnchors = SheetAnchors(area, gridsHeight, peekMin, collapsed, height, fit, raised)

    fun sameStops(other: SheetAnchors): Boolean = stops == other.stops && stops.all { height(it) == other.height(it) }

    // The offset is minus the height: a finger moving down lowers the sheet.
    fun draggable(): DraggableAnchors<SheetStop> = DraggableAnchors { stops.forEach { it at -height(it) } }

    fun nearest(height: Float): SheetStop = stops.minBy { abs(height(it) - height) }

    fun released(height: Float, velocity: Float, speed: Float): SheetStop {
        if (abs(velocity) < speed) return nearest(height)
        val byHeight = stops.sortedBy(::height)
        return if (velocity < 0f) {
            byHeight.firstOrNull { height(it) > height + 1f } ?: byHeight.last()
        } else {
            byHeight.lastOrNull { height(it) < height - 1f } ?: byHeight.first()
        }
    }
}
