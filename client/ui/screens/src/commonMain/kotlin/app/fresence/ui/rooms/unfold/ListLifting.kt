package app.fresence.ui.rooms.unfold

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import app.fresence.card.geometry.cellSize
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.media.unfold.unfoldSizes
import kotlin.math.roundToInt

/** Moves a room list up while a card opened low in it shows its media. A placement offset, so the scroll stays where it was. */
@Stable
internal class ListLifting(val viewport: () -> Rect) {
    private val places = mutableStateListOf<CardMediaPlace>()
    private var rest: LayoutCoordinates? = null
    private var moved: LayoutCoordinates? = null

    // Two cards can be open at once, the one that needs more room decides.
    private val shift: Float get() = places.maxOfOrNull { (it.lift?.lift ?: 0f) * it.p.coerceAtLeast(0f) } ?: 0f

    fun add(place: CardMediaPlace) {
        places += place
    }

    fun remove(place: CardMediaPlace) {
        places -= place
    }

    fun count(unfolding: Unfolding, density: Density) {
        val list = moved?.takeIf { it.isAttached } ?: return
        val card = unfolding.stack?.takeIf { it.isAttached } ?: return
        val still = rest?.takeIf { it.isAttached } ?: return
        val rowTop = still.positionInRoot().y + list.localPositionOf(card, Offset.Zero).y + unfolding.stands
        with(density) {
            val tileRow = cellSize(card.size.width.toDp() - unfolding.footPadding * 2) + unfolding.footPadding
            unfolding.place.liftFor(rowTop, card.size.width.toFloat(), tileRow.toPx(), viewport(), unfoldSizes())
        }
    }

    fun moves(modifier: Modifier): Modifier = modifier
        .onPlaced { rest = it }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, -shift.roundToInt()) }
        }
        .onPlaced { moved = it }
}

internal fun Modifier.liftedBy(lifting: ListLifting): Modifier = lifting.moves(this)
