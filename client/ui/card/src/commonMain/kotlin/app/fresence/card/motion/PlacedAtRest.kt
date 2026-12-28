package app.fresence.card.motion

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.observeReads

/** Like `onGloballyPositioned`, but moves while [paused] are told once, when it ends. The first place is told at once. */
internal fun Modifier.onPlacedAtRest(paused: () -> Boolean, onPlaced: (LayoutCoordinates) -> Unit) = then(PlacedAtRestElement(paused, onPlaced))

private data class PlacedAtRestElement(val paused: () -> Boolean, val onPlaced: (LayoutCoordinates) -> Unit) : ModifierNodeElement<PlacedAtRestNode>() {
    override fun create() = PlacedAtRestNode(paused, onPlaced)

    override fun update(node: PlacedAtRestNode) {
        node.onPlaced = onPlaced
        node.paused = paused
        node.follow()
    }
}

private class PlacedAtRestNode(var paused: () -> Boolean, var onPlaced: (LayoutCoordinates) -> Unit) :
    Modifier.Node(),
    GlobalPositionAwareModifierNode,
    ObserverModifierNode {
    private var held = false
    private var told = false
    private var missed: LayoutCoordinates? = null

    override fun onAttach() = follow()

    override fun onObservedReadsChanged() = follow()

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (held && told) missed = coordinates else tell(coordinates)
    }

    override fun onDetach() {
        told = false
        missed = null
    }

    fun follow() {
        observeReads { held = paused() }
        if (!held) missed?.takeIf { it.isAttached }?.let(::tell)
    }

    private fun tell(at: LayoutCoordinates) {
        told = true
        missed = null
        onPlaced(at)
    }
}
