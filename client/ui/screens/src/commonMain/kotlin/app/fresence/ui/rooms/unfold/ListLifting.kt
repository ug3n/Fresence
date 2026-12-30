package app.fresence.ui.rooms.unfold

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
    private val cards = mutableStateListOf<Unfolding>()
    private var rest: LayoutCoordinates? = null
    private var moved: LayoutCoordinates? = null
    private val shift = RetargetedShift()
    val raised: Boolean by derivedStateOf { cards.any { it.raised } }

    fun add(card: Unfolding) {
        cards += card
    }

    fun remove(card: Unfolding) {
        cards -= card
    }

    fun raisedBelow(card: Unfolding): Int {
        val top = card.top ?: return 0
        return cards.count { it.raised && (it.top ?: top) > top }
    }

    fun count(unfolding: Unfolding, density: Density) {
        val list = moved?.takeIf { it.isAttached } ?: return
        val card = unfolding.stack?.takeIf { it.isAttached } ?: return
        val still = rest?.takeIf { it.isAttached } ?: return
        val rowTop = still.positionInRoot().y + list.localPositionOf(card, Offset.Zero).y + unfolding.stands
        with(density) {
            val tileRow = cellSize(card.size.width.toDp() - unfolding.footPadding * 2) + unfolding.footPadding
            unfolding.place.liftFor(rowTop, card.size.width.toFloat(), tileRow.toPx(), viewport(), unfoldSizes(card.size.width.toFloat()))
        }
    }

    fun moves(modifier: Modifier): Modifier = modifier
        .onPlaced { rest = it }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, -shift.over(cards).roundToInt()) }
        }
        .onPlaced { moved = it }
}

/**
 * One shift aimed at the lift of the card showing its media, at none once no card does. The flight of that card drives
 * it from wherever it stood, so it stays in step with the unfold and a second card takes over without a jump.
 */
private class RetargetedShift {
    private var lead: CardMediaPlace? = null
    private var opening = false
    private var from = 0f
    private var fromP = 0f
    private var drawn = 0f
    private var drawnP = 0f

    fun over(cards: List<Unfolding>): Float {
        val showing = cards.firstOrNull { it.open }?.place
        val place = showing ?: lead?.takeIf { led -> cards.any { it.place === led } }
        if (place == null) {
            lead = null
            drawn = 0f
            return drawn
        }
        if (place !== lead || (showing != null) != opening) aim(place, showing != null)
        val lift = place.lift?.lift
        val to = if (opening) lift ?: from else 0f
        val end = if (opening) 1f else 0f
        val at = if (end == fromP) to else from + (to - from) * (place.p - fromP) / (end - fromP)
        drawn = at.coerceIn(0f, maxOf(from, lift ?: 0f))
        drawnP = place.p
        return drawn
    }

    private fun aim(place: CardMediaPlace, opens: Boolean) {
        from = drawn
        fromP = when {
            drawn == 0f -> 0f
            place === lead -> drawnP
            else -> place.p
        }
        lead = place
        opening = opens
    }
}

internal fun Modifier.liftedBy(lifting: ListLifting): Modifier = lifting.moves(this)

internal fun Modifier.raisedBy(lifting: ListLifting): Modifier = layered { if (lifting.raised) 1f else 0f }

internal fun Modifier.layered(layer: () -> Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { placeable.place(0, 0, zIndex = layer()) }
}
