package app.fresence.ui.layer

import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import app.fresence.uikit.now

// With any accessibility service on, Compose rebuilds the semantics tree of the window on the main thread up to every
// 100 ms while a scroll container in it moves, so services like Grammarly cost frames on every scroll. A cleared
// ancestor takes a moving device pager out of the tree, and a cleared room list leaves only its own node to rebuild.
internal fun Modifier.clearSemanticsWhile(cleared: () -> Boolean): Modifier = this then ClearSemanticsElement(cleared)

private data class ClearSemanticsElement(val cleared: () -> Boolean) : ModifierNodeElement<ClearSemanticsNode>() {
    override fun create() = ClearSemanticsNode(cleared)

    override fun update(node: ClearSemanticsNode) {
        node.cleared = cleared
        node.follow()
    }
}

private class ClearSemanticsNode(var cleared: () -> Boolean) :
    Modifier.Node(),
    SemanticsModifierNode,
    ObserverModifierNode {
    override var shouldClearDescendantSemantics = false
        private set

    override fun onAttach() = follow()

    override fun onObservedReadsChanged() = follow()

    fun follow() {
        var now = false
        observeReads { now = cleared() }
        if (now == shouldClearDescendantSemantics) return
        shouldClearDescendantSemantics = now
        invalidateSemantics()
    }

    override fun SemanticsPropertyReceiver.applySemantics() = Unit
}
