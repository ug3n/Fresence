package app.fresence.ui.room

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hold_sticker
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource

private val RingStroke = 3.dp
private val RingGap = 4.dp
private const val RING_DELAY_MS = 180
private const val LATE_EVENT_GRACE_MS = 16
private const val HOLD_MS = 500
private const val HOME_PX = 1f
private const val DRIFT_SLOPS = 4

private enum class HoldEnd { HELD, MOVED, LIFTED }

private suspend fun AwaitPointerEventScope.awaitHold(id: PointerId, from: Offset, onCharging: () -> Unit): HoldEnd {
    stillHeld(id, from, RING_DELAY_MS)?.let { return it }
    stillHeld(id, from, LATE_EVENT_GRACE_MS)?.let { return it }
    onCharging()
    return stillHeld(id, from, HOLD_MS - RING_DELAY_MS) ?: HoldEnd.HELD
}

private suspend fun AwaitPointerEventScope.stillHeld(id: PointerId, from: Offset, forMs: Int): HoldEnd? =
    withTimeoutOrNull(forMs.toLong()) { awaitLeave(id, from) }

private suspend fun AwaitPointerEventScope.awaitLeave(id: PointerId, from: Offset): HoldEnd {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return HoldEnd.LIFTED
        if (!change.pressed) return HoldEnd.LIFTED
        if (change.isConsumed || (change.position - from).getDistance() > viewConfiguration.touchSlop) return HoldEnd.MOVED
        // A list consumes its scroll in the Main pass after this child has seen the move, and the card then rides under the finger within the slop.
        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == id && it.isConsumed }) return HoldEnd.MOVED
    }
}

private fun LayoutCoordinates.isHome(home: Offset) = isAttached && (positionInRoot() - home).getDistance() <= HOME_PX

private suspend fun AwaitPointerEventScope.awaitCardHome(id: PointerId, card: LayoutCoordinates, home: Offset, down: Offset): Offset? {
    var takenByList = false
    val drift = viewConfiguration.touchSlop * DRIFT_SLOPS
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == id } ?: return null
        if (!change.pressed || !card.isAttached) return null
        if (change.isConsumed) takenByList = true
        val nearDown = (change.position - down).getDistance() <= drift
        if (takenByList && nearDown && card.isHome(home)) return change.position
    }
}

// A secondary-button press is not a down change on desktop, so awaitFirstDown never sees it.
private suspend fun AwaitPointerEventScope.awaitSecondaryPresses(menu: HoldMenu, card: HeldCard) {
    while (true) {
        val press = awaitPointerEvent()
        val at = press.changes.firstOrNull()?.position ?: continue
        if (press.type != PointerEventType.Press || !press.buttons.isSecondaryPressed) continue
        if (!card.claims(at)) menu.held(card, card.rootOf(at))
    }
}

private suspend fun AwaitPointerEventScope.awaitCardHeld(down: PointerInputChange, menu: HoldMenu, card: HeldCard, haptics: () -> Haptics): Boolean {
    val placed = card.coordinates?.takeIf { it.isAttached }
    val home = placed?.positionInRoot()
    var from = down.position
    var rearmed = false
    while (true) {
        val press = menu.pressDown(card)
        val end = try {
            awaitHold(down.id, from) {
                press.charge(prepare = !rearmed)
                haptics().play(Haptic.HOLD_CHARGING)
            }
        } finally {
            val lastCharge = press.end()
            if (lastCharge) haptics().stop()
        }
        if (end == HoldEnd.HELD && (!rearmed || placed?.isHome(checkNotNull(home)) == true)) return true
        if (end == HoldEnd.LIFTED || placed == null || home == null) return false
        from = awaitCardHome(down.id, placed, home, down.position) ?: return false
        rearmed = true
    }
}

// Actions sit on the held card itself, so one can be under a finger that never moved: only a slide reaches it. The slide is
// measured in root coordinates, because the card scrolls into view under a resting finger.
private suspend fun AwaitPointerEventScope.slideToItem(down: PointerInputChange, menu: HoldMenu, card: HeldCard, haptics: () -> Haptics) {
    val pressed = card.rootOf(down.position)
    var slid = false
    try {
        // The Initial pass takes the slide before the device pager and the room grid scroll on it.
        do {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return
            // Compose delivers a system cancel as a release that is already consumed.
            if (!menu.open || (!change.pressed && change.isConsumed)) return
            change.consume()
            val at = card.rootOf(change.position)
            slid = slid || (at != null && pressed != null && (at - pressed).getDistance() > viewConfiguration.touchSlop)
            val hovered = if (slid) menu.itemUnder(change.position) else null
            if (hovered != null && hovered != menu.hovered) haptics().play(Haptic.MENU_HOVERED)
            menu.hovered = hovered
        } while (change.pressed)
        menu.hovered?.let(menu::pick)
    } finally {
        menu.hovered = null
    }
}

private suspend fun AwaitPointerEventScope.swallowRest(id: PointerId) {
    do {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return
        change.consume()
    } while (change.pressed)
}

@Composable
internal fun Modifier.shakesWhenFull(menu: HoldMenu, target: HoldTarget): Modifier {
    val account = (target as? HoldTarget.Friend)?.account ?: return this
    val shift = remember { Animatable(0f) }
    LaunchedEffect(menu, account) {
        snapshotFlow { menu.refusal }.drop(1).collectLatest { if (it?.account == account) shift.animateTo(0f, Motion.refused) }
    }
    return graphicsLayer { translationX = shift.value * density }
}

@Composable
private fun Modifier.speaksSticker(menu: HoldMenu, card: HeldCard, target: HoldTarget): Modifier {
    if (target !is HoldTarget.Friend) return this
    val label = stringResource(Res.string.hold_sticker)
    return semantics {
        onLongClick(label) {
            menu.held(card, null)
            true
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitHold(menu: HoldMenu, card: HeldCard, haptics: () -> Haptics) {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (card.claims(down.position) || !awaitCardHeld(down, menu, card, haptics)) return
    val friend = card.target as? HoldTarget.Friend
    if (friend?.full != true) haptics().play(Haptic.HOLD_DONE)
    menu.held(card, card.rootOf(down.position))
    if (friend == null) slideToItem(down, menu, card, haptics) else swallowRest(down.id)
}

@Composable
internal fun Modifier.holdMenu(menu: HoldMenu, haptics: Haptics, target: HoldTarget = HoldTarget.Own, card: HeldCard = rememberHeldCard(menu)): Modifier {
    val currentHaptics by rememberUpdatedState(haptics)
    card.target = target
    return speaksSticker(menu, card, target).bringIntoViewRequester(card.requester).onGloballyPositioned { menu.placed(card, it) }.pointerInput(menu) {
        awaitPointerEventScope { awaitSecondaryPresses(menu, card) }
    }.pointerInput(menu) {
        awaitEachGesture { awaitHold(menu, card) { currentHaptics } }
    }
}

@Composable
internal fun Modifier.opensHoldMenu(card: HeldCard, haptics: Haptics, target: HoldTarget, enabled: Boolean): Modifier {
    val menu = card.menu ?: return this
    val pointed = if (menu.pointerHover && target is HoldTarget.Own) hoverable(card.pointer) else this
    return if (enabled && menu.opensOn(target)) pointed.holdMenu(menu, haptics, target, card) else pointed
}

@Composable
fun Modifier.holdRing(menu: HoldMenu, target: HoldTarget = HoldTarget.Own): Modifier {
    val color = MaterialTheme.colorScheme.primary
    val progress = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(menu, target) {
        snapshotFlow { menu.chargingTarget == target }.collectLatest { charging ->
            if (charging) {
                alpha.snapTo(1f)
                progress.animateTo(1f, tween(HOLD_MS - RING_DELAY_MS, easing = LinearEasing))
            } else {
                alpha.animateTo(0f, Motion.swapOut)
                progress.snapTo(0f)
            }
        }
    }
    return drawBehind {
        val sweep = 360f * progress.value
        if (sweep == 0f || alpha.value == 0f) return@drawBehind
        val inset = -(RingGap + RingStroke / 2).toPx()
        drawArc(
            color,
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - 2 * inset, size.height - 2 * inset),
            alpha = alpha.value,
            style = Stroke(RingStroke.toPx()),
        )
    }
}
