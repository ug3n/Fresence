package app.fresence.card.cat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.toSize
import app.fresence.card.tile.playsMedia
import app.fresence.card.tile.showsNumber
import app.fresence.model.WidgetView
import kotlin.math.abs

private object CatCardKey

internal data class CatCardElement(val cat: CardCat) : ModifierNodeElement<CatCardNode>() {
    override fun create() = CatCardNode(cat)

    override fun update(node: CatCardNode) = node.host(cat)

    override fun InspectorInfo.inspectableProperties() {
        name = "catCard"
    }
}

internal class CatCardNode(hosted: CardCat) :
    Modifier.Node(),
    TraversableNode {
    override val traverseKey: Any = CatCardKey
    val seats = mutableSetOf<CatSeatNode>()
    val header = mutableSetOf<KeepsClearNode>()
    var cat by mutableStateOf(hosted)
        private set

    override fun onAttach() {
        cat.card = this
    }

    override fun onDetach() {
        cat.card = null
    }

    fun host(next: CardCat) {
        cat.card = null
        cat = next
        next.card = this
    }

    val coordinates: LayoutCoordinates get() = requireLayoutCoordinates()
}

private fun Modifier.Node.catCard(): CatCardNode? = findNearestAncestor(CatCardKey) as? CatCardNode

@Composable
internal fun Modifier.catSeat(view: WidgetView, shape: Shape): Modifier =
    if (LocalRoomCat.current == null) this else this then CatSeatElement(SeatShows(music = view.playsMedia(), number = view.showsNumber()), shape)

internal data class SeatShows(val music: Boolean, val number: Boolean)

private data class CatSeatElement(val shows: SeatShows, val shape: Shape) : ModifierNodeElement<CatSeatNode>() {
    override fun create() = CatSeatNode(shows, shape)

    override fun update(node: CatSeatNode) {
        node.shows = shows
        node.shape = shape
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "catSeat"
    }
}

internal class CatSeatNode(var shows: SeatShows, var shape: Shape) :
    Modifier.Node(),
    LayoutModifierNode {
    private var card: CatCardNode? = null

    override fun onAttach() {
        card = catCard()?.also { it.seats += this }
    }

    override fun onDetach() {
        card?.let { it.seats -= this }
        card = null
    }

    val coordinates: LayoutCoordinates get() = requireLayoutCoordinates()

    fun edge(x: Float, unit: Float, deep: Float): TileEdge {
        val size = coordinates.size.toSize()
        return TileEdge(shape.createOutline(size, requireLayoutDirection(), requireDensity()), size, x, unit, deep)
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val sitting = card?.cat?.takeIf { it.sitsOn(this@CatSeatNode) }
            if (sitting == null) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val visit = sitting.moving() ?: return@placeWithLayer
                    translationY = visit.shift * density
                    rotationZ = visit.tilt
                }
            }
        }
    }
}

@Composable
fun Modifier.keepsClearOfCat(): Modifier = if (LocalRoomCat.current == null) this else this then KeepsClearElement

private object KeepsClearElement : ModifierNodeElement<KeepsClearNode>() {
    override fun create() = KeepsClearNode()

    override fun update(node: KeepsClearNode) = Unit

    override fun hashCode() = 0

    override fun equals(other: Any?) = other === this

    override fun InspectorInfo.inspectableProperties() {
        name = "keepsClearOfCat"
    }
}

internal class KeepsClearNode : Modifier.Node() {
    private var card: CatCardNode? = null

    override fun onAttach() {
        card = catCard()?.also { it.header += this }
    }

    override fun onDetach() {
        card?.let { it.header -= this }
        card = null
    }

    val coordinates: LayoutCoordinates get() = requireLayoutCoordinates()
}

internal class CatNeed(val side: Float, val tall: Float, val clear: Float)

internal fun freeSpot(tile: Rect, header: List<Rect>, need: CatNeed, wished: Float? = null): Float? {
    val from = tile.left + need.side
    val to = tile.right - need.side
    if (from > to || tile.top < need.tall) return null
    val taken = header.filter { it.bottom > tile.top - need.tall && it.top < tile.top }
        .map { it.left - need.clear to it.right + need.clear }
    val middle = (from + to) / 2
    val offered = if (wished == null) taken.flatMap { listOf(it.first, it.second) } + middle else listOf(wished)
    return offered
        .filter { x -> x in from..to && taken.none { x > it.first && x < it.second } }
        .minByOrNull { abs(it - middle) }
}
