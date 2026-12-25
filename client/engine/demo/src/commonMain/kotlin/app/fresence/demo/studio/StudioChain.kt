package app.fresence.demo.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.gestureOwner
import kotlin.math.roundToInt

private val RowHeight = 44.dp
private val MoveHeight = 24.dp
private val MarkerHeight = 3.dp
private const val LEFT_BEHIND_ALPHA = 0.35f
private const val PERCENT = 100
private const val MS_PER_SECOND = 1000

// The row the finger carries and where it is, in the queue's own frame; a drop lands in the slot above the first row whose middle is below the finger.
@Stable
private class QueueDrag {
    var held by mutableStateOf<Int?>(null)
    var y by mutableFloatStateOf(0f)
    var grab by mutableFloatStateOf(0f)
    val rows = mutableStateMapOf<Int, Rect>()
    var frame: LayoutCoordinates? = null

    fun inFrame(of: LayoutCoordinates?, y: Float): Float {
        val frame = frame?.takeIf { it.isAttached } ?: return y
        return if (of != null && of.isAttached) frame.localPositionOf(of, Offset(0f, y)).y else y
    }

    fun boundsOf(of: LayoutCoordinates): Rect = frame?.takeIf { it.isAttached && of.isAttached }?.localBoundingBoxOf(of) ?: Rect.Zero

    fun slot(size: Int): Int = (0 until size).count { i -> rows[i]?.let { it.center.y < y } ?: false }
}

@Composable
internal fun ChainEditor(pick: StudioPick, states: List<String>, events: TileStudioEvents) {
    val drag = remember { QueueDrag() }
    val chain = pick.chain
    val held = drag.held
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(Modifier.zIndex(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Box(Modifier.onGloballyPositioned { drag.frame = it }) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    chain.forEachIndexed { i, name ->
                        if (i > 0) MoveRow(pick, i - 1) { events.playFrom(i - 1, pick.steps) }
                        StateRow(drag, pick, i, name, events)
                    }
                }
                if (held != null) {
                    val slot = drag.slot(chain.size)
                    if (slot != held && slot != held + 1) SlotMarker(drag, slot, chain.size)
                    LiftedRow(drag, chain[held])
                }
            }
        }
        AddState(states, onAdd = { events.insert(chain.size, it) })
    }
}

private fun TileStudioEvents.playFrom(step: Int, steps: Int) {
    seek(step.toFloat() / steps)
    play()
}

@Composable
private fun StateRow(drag: QueueDrag, pick: StudioPick, i: Int, name: String, events: TileStudioEvents) {
    val colors = MaterialTheme.colorScheme
    val current = i == pick.step || i == pick.step + 1
    var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val handlers = GestureHandlers(
        onDragStart = { touch ->
            drag.grab = touch.down.y
            drag.y = drag.inFrame(at, touch.position.y)
            drag.held = i
        },
        onDrag = { touch -> drag.y = drag.inFrame(at, touch.position.y) },
        onTap = { events.seek(i.toFloat() / pick.steps) },
        onEnd = { effect, _ ->
            if (effect == GestureEffect.Released && drag.held == i) events.move(i, drag.slot(pick.chain.size))
            if (drag.held == i) drag.held = null
        },
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .onGloballyPositioned {
                at = it
                drag.rows[i] = drag.boundsOf(it)
            }
            .graphicsLayer { alpha = if (drag.held == i) LEFT_BEHIND_ALPHA else 1f }
            .background(if (current) colors.secondaryContainer else Color.Transparent)
            .gestureOwner(i to name, handlers, mouseSlop = true, liftOnHold = { it == PointerType.Touch })
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol("drag_indicator", size = 20.dp, tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        IconButton(onClick = { events.remove(i) }, enabled = pick.chain.size > 2) { Symbol("close", size = 20.dp, contentDescription = "Drop $name") }
    }
}

@Composable
private fun MoveRow(pick: StudioPick, step: Int, onPlay: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val text = when {
        step == pick.step && pick.at > 0f && pick.at < 1f -> "moving ${(pick.at * PERCENT).toInt().coerceAtLeast(1)}%"
        step == 0 || pick.hold == 0 -> "move"
        else -> "${seconds(pick.hold)} pause, then move"
    }
    val played = step < pick.step || step == pick.step && pick.at > 0f
    Pressable(onClick = onPlay, Modifier.fillMaxWidth().height(MoveHeight)) {
        Row(Modifier.padding(start = 21.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(if (played) colors.primary else colors.outlineVariant))
            Spacer(Modifier.width(18.dp))
            Symbol("play_arrow", size = 14.dp, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            Caption(text)
        }
    }
}

@Composable
private fun LiftedRow(drag: QueueDrag, name: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().height(RowHeight).offset { IntOffset(0, (drag.y - drag.grab).roundToInt()) },
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceContainerHighest,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol("drag_indicator", size = 20.dp, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(name, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun SlotMarker(drag: QueueDrag, slot: Int, size: Int) {
    val y = if (slot < size) drag.rows[slot]?.top else drag.rows[size - 1]?.bottom
    Box(
        Modifier
            .offset { IntOffset(0, (y ?: return@offset IntOffset.Zero).roundToInt()) }
            .padding(horizontal = 8.dp)
            .fillMaxWidth()
            .height(MarkerHeight)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(MarkerHeight)),
    )
}

@Composable
private fun AddState(states: List<String>, onAdd: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Symbol("add", size = 18.dp)
            Spacer(Modifier.width(6.dp))
            Text("Add state")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            states.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    open = false
                    onAdd(name)
                })
            }
        }
    }
}

internal fun seconds(ms: Int): String = if (ms % MS_PER_SECOND == 0) "${ms / MS_PER_SECOND} s" else "${ms / MS_PER_SECOND.toFloat()} s"
