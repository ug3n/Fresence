package app.fresence.ui.layer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/** Where a node stands, worked out for a reader only: a page that moves with nobody reading writes no state. */
@Stable
internal class NodePlace<T>(private val nowhere: T, private val read: (LayoutCoordinates) -> T) {
    private val moves = mutableIntStateOf(0)
    private var latest: LayoutCoordinates? = null
    private var last = nowhere
    private var stale = false
    private var watched = false

    val coordinates: LayoutCoordinates? get() = latest?.takeIf { it.isAttached }

    val value: T
        get() {
            moves.intValue
            watched = true
            if (stale) refresh()
            return last
        }

    fun placed(at: LayoutCoordinates) {
        latest = at
        stale = true
        if (watched) tellIfMoved()
    }

    fun clear() {
        latest = null
        stale = false
        if (last == nowhere) return
        last = nowhere
        moves.intValue++
    }

    private fun tellIfMoved() {
        val before = last
        refresh()
        if (last == before) return
        watched = false
        moves.intValue++
    }

    private fun refresh() {
        stale = false
        coordinates?.let { last = read(it) }
    }
}

internal fun Modifier.placedAs(place: NodePlace<*>): Modifier = onGloballyPositioned(place::placed)
