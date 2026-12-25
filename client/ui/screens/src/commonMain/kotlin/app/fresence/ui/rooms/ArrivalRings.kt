package app.fresence.ui.rooms

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import app.fresence.model.AccountId
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.delay

internal suspend fun Animatable<Float, AnimationVector1D>.ringOnce() {
    snapTo(0f)
    animateTo(1f, Motion.ripple)
}

internal fun Modifier.arrivalRings(ring: Color, progress: () -> Float): Modifier = drawBehind {
    ring(ring, Rect(Offset.Zero, size), progress())
}

private fun DrawScope.ring(color: Color, card: Rect, p: Float) {
    if (p <= 0f || p >= 1f) return
    val grown = card.inflate(p * RingGrow.toPx())
    drawRoundRect(
        color.copy(alpha = 1f - p),
        topLeft = grown.topLeft,
        size = grown.size,
        cornerRadius = CornerRadius(CardCorner.toPx() + p * RingGrow.toPx()),
        style = Stroke(RingStroke.toPx()),
    )
}

// A scrolling list clips its cards at its edges, so the list draws the rings around itself instead of the card.
@Stable
internal class CardRings {
    val pulse = Animatable(0f)
    private var list: LayoutCoordinates? = null
    private var card: LayoutCoordinates? = null

    val ringed = Modifier.onPlaced { card = it }

    fun around(color: Color): Modifier = Modifier.onPlaced { list = it }.drawBehind {
        val p = pulse.value
        val list = list?.takeIf { it.isAttached } ?: return@drawBehind
        val card = card?.takeIf { it.isAttached } ?: return@drawBehind
        val margin = (RingGrow + RingStroke).toPx()
        clipRect(-margin, -margin, size.width + margin, size.height + margin) { ring(color, list.localBoundingBoxOf(card, clipBounds = false), p) }
    }
}

@Stable
internal class RoomRings(private val rings: Map<AccountId, CardRings>, color: Color) {
    val around: Modifier = rings.values.fold(Modifier as Modifier) { all, card -> all.then(card.around(color)) }

    fun on(card: AccountId): Modifier = rings[card]?.ringed ?: Modifier
}

@Composable
internal fun rememberRoomRings(ui: RoomUiState, friend: AccountId?, onArrive: () -> Unit): RoomRings {
    val inviter = rememberInviterRings(ui)
    val arrival = rememberArrivalRings(ui, friend, onArrive)
    val color = MaterialTheme.colorScheme.outlineVariant
    return remember(ui.inviter, inviter, friend, arrival, color) {
        RoomRings(
            buildMap {
                if (friend != null) put(friend, arrival)
                ui.inviter?.let { account -> inviter?.let { put(account, it) } }
            },
            color,
        )
    }
}

private class Awaited(var waiting: Boolean = false)

@Composable
private fun rememberInviterRings(ui: RoomUiState): CardRings? {
    val inviter = ui.inviter ?: return null
    return rememberRingsOf(inviter, ui)
}

@Composable
private fun rememberRingsOf(inviter: AccountId, ui: RoomUiState): CardRings {
    val card = ui.cards.firstOrNull { it.account == inviter }
    val waiting = (card as? SealedUi)?.why is SealedWhy.KeyMissing
    val open = card is PersonUi
    val rings = remember(inviter) { CardRings() }
    val awaited = remember(inviter) { Awaited() }
    LaunchedEffect(inviter, waiting, open) {
        if (waiting) awaited.waiting = true
        if (open && awaited.waiting) {
            awaited.waiting = false
            delay(RING_AFTER_OPEN_MS)
            rings.pulse.ringOnce()
        }
    }
    return rings
}

// The first friend enters the lane of a sample, then a ring ripples out of their card and the handoff is over.
@Composable
private fun rememberArrivalRings(ui: RoomUiState, friend: AccountId?, onDone: () -> Unit): CardRings {
    val here = friend != null && ui.cards.any { it.account == friend && it is PersonUi }
    val rings = remember { CardRings() }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(friend, here) {
        if (!here) return@LaunchedEffect
        delay(RING_AFTER_OPEN_MS)
        rings.pulse.ringOnce()
        done()
    }
    return rings
}

private const val RING_AFTER_OPEN_MS = 350L
private val RingGrow = 12.dp
private val RingStroke = 2.dp
