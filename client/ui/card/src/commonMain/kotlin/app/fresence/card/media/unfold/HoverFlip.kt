package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

internal const val HOVER_DWELL_MS = 40L

/**
 * Which thumbnail a resting mouse asks for. Positions are in root coordinates: the card moves under a still mouse, and
 * an event at an unchanged position is layout moving, not the hand.
 */
internal class HoverFlip(private val slop: Float, private val dwellMs: Long = HOVER_DWELL_MS) {
    private var start: Offset? = null
    private var last: Offset? = null
    private var sideways = false
    private var under: Int? = null
    private var since = 0L
    private var pending = false

    val dwellSince: Long? get() = since.takeIf { pending }

    fun opened(at: Offset?) {
        last = at
        forget()
    }

    fun moved(to: Offset, under: Int?, uptimeMs: Long) {
        if (to == last) return
        last = to
        val from = start ?: to.also { start = it }
        sideways = sideways || abs(to.x - from.x) > slop
        if (!sideways || under == this.under) return
        this.under = under
        since = uptimeMs
        pending = under != null
    }

    fun due(uptimeMs: Long): Int? {
        if (!pending || uptimeMs - since < dwellMs) return null
        pending = false
        return under
    }

    /** Wheel, key, arrow button, close: the mouse has to travel sideways again before it flips. */
    fun forget() {
        start = last
        sideways = false
        under = null
        pending = false
    }
}
