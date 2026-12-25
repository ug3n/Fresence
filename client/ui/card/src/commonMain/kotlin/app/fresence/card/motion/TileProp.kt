package app.fresence.card.motion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.TraversableNode.Companion.TraverseDescendantsAction
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.traverseDescendants
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints

internal enum class TileProp { BIG_VALUE }

internal data class PropPose(
    val shift: Offset = Offset.Zero,
    val turn: Float = 0f,
    val zoom: Float = 1f,
    val alpha: Float = 1f,
    val pivot: TransformOrigin = TransformOrigin.Center,
)

internal fun Modifier.prop(prop: TileProp): Modifier = this then TilePropElement(prop)

private object TilePropKey

private data class TilePropElement(val prop: TileProp) : ModifierNodeElement<TilePropNode>() {
    override fun create() = TilePropNode(prop)

    override fun update(node: TilePropNode) {
        node.prop = prop
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tileProp"
        properties["prop"] = prop
    }
}

internal class TilePropNode(var prop: TileProp) :
    Modifier.Node(),
    LayoutModifierNode,
    TraversableNode {
    override val traverseKey: Any = TilePropKey

    var pose by mutableStateOf<(() -> PropPose)?>(null)

    val coordinates: LayoutCoordinates get() = requireLayoutCoordinates()

    override fun onDetach() {
        pose = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val held = pose
            if (held == null) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val at = held()
                    transformOrigin = at.pivot
                    translationX = at.shift.x * density
                    translationY = at.shift.y * density
                    rotationZ = at.turn
                    scaleX = at.zoom
                    scaleY = at.zoom
                    alpha = at.alpha
                }
            }
        }
    }
}

internal fun DelegatableNode.findProp(prop: TileProp): TilePropNode? {
    var found: TilePropNode? = null
    traverseDescendants(TilePropKey) { node ->
        found = (node as? TilePropNode)?.takeIf { it.prop == prop }
        if (found == null) TraverseDescendantsAction.ContinueTraversal else TraverseDescendantsAction.CancelTraversal
    }
    return found
}
