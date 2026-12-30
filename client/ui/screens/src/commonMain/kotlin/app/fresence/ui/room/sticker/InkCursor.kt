package app.fresence.ui.room.sticker

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.paperInk
import app.fresence.uikit.Haptics
import app.fresence.uikit.onMouse
import app.fresence.uikit.pointer.HiddenPointer
import app.fresence.uikit.scroll.WheelLatch
import app.fresence.uikit.scroll.stepPerWheelNotch
import fresence.content.v1.Ink

private const val THINNER = '['
private const val THICKER = ']'
private val RingGap = 3.dp
private val RingLeast = 6.dp
private val RingLine = 1.dp

@Composable
internal fun Modifier.mousePen(draft: StickerDraft, haptics: Haptics, open: Boolean): Modifier {
    val wheel = remember(draft) { WheelLatch { draft.stepWidth(-it) } }
    val sized = if (draft.tool == StickerTool.PEN) Modifier.stepPerWheelNotch(wheel) else Modifier
    return drawsOn(draft, haptics, open).then(sized).pointerHoverIcon(HiddenPointer)
        .onMouse(draft) { change, inside -> draft.mouse = change.position.takeIf { inside || change.pressed } }
}

@Composable
internal fun InkCursor(draft: StickerDraft, modifier: Modifier = Modifier) {
    val ink = paperInk(draft.ink, draft.paper, draft.color)
    val black = paperInk(Ink.INK_BLACK, draft.paper)
    Canvas(modifier) {
        val at = draft.mouse ?: return@Canvas
        val unit = paperUnit(size.width)
        val ring = Stroke(RingLine.toPx())
        if (draft.rubbing || draft.tool == StickerTool.ERASER) {
            drawCircle(black, ERASER_REACH * unit, at, style = ring)
        } else {
            val radius = draft.width * unit / 2
            drawCircle(ink, radius, at)
            drawCircle(ink, maxOf(radius + RingGap.toPx(), RingLeast.toPx()), at, style = ring)
        }
    }
}

// The typed sign, not the key: on a Russian layout the same keys type letters, and typing starts a text.
private fun StickerDraft.takesWidthKey(event: KeyEvent): Boolean {
    val sign = event.utf16CodePoint.toChar()
    if (tool != StickerTool.PEN || (sign != THINNER && sign != THICKER)) return false
    if (event.type == KeyEventType.KeyDown) stepWidth(if (sign == THICKER) 1 else -1)
    return true
}

internal fun StickerDraft.takesKey(event: KeyEvent, onSend: () -> Unit): Boolean {
    val down = event.type == KeyEventType.KeyDown && event.isCtrlPressed
    when {
        down && event.key == Key.Enter -> onSend()
        down && (event.key == Key.Y || event.key == Key.Z && event.isShiftPressed) -> redo()
        down && event.key == Key.Z -> undo()
        else -> return takesWidthKey(event)
    }
    return true
}
