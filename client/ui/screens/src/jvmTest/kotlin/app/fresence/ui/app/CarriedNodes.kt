package app.fresence.ui.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import java.lang.reflect.Method

private val nodeClass = Class.forName("androidx.compose.ui.node.LayoutNode")
private val childrenOf: Method = nodeClass.methods.first { it.name.startsWith("getChildren") && it.parameterCount == 0 }
private val underLayer: Method = nodeClass.methods.first { it.name.startsWith("getHasPositionalLayerTransformationsInOffsetFromRoot") }

/**
 * Nodes that a layer moved in the last frame. Compose walks every node under a layer that moves, scales or turns, each
 * up to the root, in every frame of the motion; a node moved by its placement costs nothing below itself.
 */
@OptIn(ExperimentalTestApi::class)
internal class CarriedNodes(private val test: ComposeUiTest) {
    private var last = emptyMap<LayoutInfo, Offset>()

    fun next(): Set<LayoutInfo> {
        var root: LayoutInfo = test.onRoot().fetchSemanticsNode().layoutInfo
        while (true) root = root.parentInfo ?: break
        val now = HashMap<LayoutInfo, Offset>()
        collect(root, now)
        val moved = now.filter { (node, at) -> last[node]?.let { it != at } == true }.keys
        last = now
        return moved
    }

    private fun collect(node: LayoutInfo, into: MutableMap<LayoutInfo, Offset>) {
        if (!node.isPlaced) return
        if (underLayer(node) as Boolean) into[node] = node.coordinates.positionInRoot()
        (childrenOf(node) as List<*>).forEach { collect(it as LayoutInfo, into) }
    }
}
