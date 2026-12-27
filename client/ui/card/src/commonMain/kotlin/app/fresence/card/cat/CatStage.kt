package app.fresence.card.cat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.eachFrame
import kotlin.math.roundToInt

const val CAT_HEAD_TAG = "cat_head"
private val HeadShape = RoundedCornerShape((HEAD_CORNER * PEEK_SCALE + HEAD_MARGIN).dp)

@Composable
fun CatColumn(takesCat: Boolean, online: Boolean, padding: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val cat = LocalRoomCat.current?.let { rememberCardCat(it, takesCat, online) }
    Box(if (cat == null) modifier else modifier.then(CatCardElement(cat)), propagateMinConstraints = true) {
        Column(Modifier.padding(padding), content = content)
        if (cat?.visit != null) CatStage(cat, Modifier.matchParentSize())
    }
}

@Composable
private fun rememberCardCat(room: RoomCat, takesCat: Boolean, online: Boolean): CardCat {
    val cat = remember(room) { CardCat(room) }
    val shown = LocalTilesShown.current
    SideEffect {
        cat.enabled = takesCat
        cat.online = online
        cat.pageShown = shown
        if (!takesCat) cat.leave()
    }
    DisposableEffect(room, cat) {
        room.joined(cat)
        onDispose {
            room.left(cat)
            cat.leave()
        }
    }
    return cat
}

@Composable
private fun CatStage(cat: CardCat, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.catInk()
    val shown by LocalTilesShown.current
    val headOut by remember(cat) { derivedStateOf { cat.head != null } }
    LaunchedEffect(cat, shown) {
        if (!shown) cat.leave()
        eachFrame({ cat.visit != null }, cat::frame)
    }
    Box(modifier.graphicsLayer().drawBehind { cat.draw(this, ink) }) {
        if (headOut) Box(Modifier.overHead(cat).clip(HeadShape).claimsHold(cardAmbient().claims).then(HeadTapElement(cat)).testTag(CAT_HEAD_TAG))
    }
}

private fun Modifier.overHead(cat: CardCat) = layout { measurable, _ ->
    val head = cat.head
    if (head == null) {
        layout(0, 0) {}
    } else {
        val placeable = measurable.measure(Constraints.fixed(head.width.roundToInt(), head.height.roundToInt()))
        layout(0, 0) { placeable.place(head.left.roundToInt(), head.top.roundToInt()) }
    }
}

private data class HeadTapElement(val cat: CardCat) : ModifierNodeElement<HeadTapNode>() {
    override fun create() = HeadTapNode(cat)

    override fun update(node: HeadTapNode) {
        node.cat = cat
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "catHeadTap"
    }
}

private class HeadTapNode(var cat: CardCat) :
    DelegatingNode(),
    CompositionLocalConsumerModifierNode {
    init {
        delegate(
            SuspendingPointerInputModifierNode {
                awaitEachGesture {
                    if (pressedInPlace { cat.pressed() }) {
                        currentValueOf(LocalHaptics)?.play(Haptic.CAT_PETTED)
                        cat.tapped()
                    }
                }
            },
        )
    }
}

private suspend fun AwaitPointerEventScope.pressedInPlace(onPress: () -> Unit): Boolean {
    val down = awaitFirstDown().also { it.consume() }
    onPress()
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return false
        val moved = (change.position - down.position).getDistance() > viewConfiguration.touchSlop
        if (moved || (change.pressed && takenByScroll(down))) return false
        if (!change.pressed) {
            change.consume()
            return true
        }
    }
}

private suspend fun AwaitPointerEventScope.takenByScroll(down: PointerInputChange): Boolean =
    awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }
