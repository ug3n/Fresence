package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.HistoricalChange
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.unit.dp
import app.fresence.model.GridPoint
import app.fresence.model.MOUSE_LAG_MS
import app.fresence.model.StrokeSmoother
import app.fresence.model.TOUCH_LAG_MS
import app.fresence.model.ruledLine
import app.fresence.model.snapShape
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics

private const val HOLD_MS = 500L
private val HoldSlop = 6.dp

internal class PenLine(down: Offset, private var now: Long, lagMs: Float, private val side: Float, private val slop: Float) {
    private val smoother = StrokeSmoother(lagMs)
    private val raw = mutableListOf<GridPoint>()
    private var anchor = down
    private var anchorAt = now
    private var moved = false
    private var tried = false
    private var ruled = false
    var shape: List<GridPoint>? = null
        private set

    val holding: Boolean get() = moved && !tried && !ruled
    val holdIn: Long get() = (anchorAt + HOLD_MS - now).coerceAtLeast(1)
    val heldLongEnough: Boolean get() = holding && now - anchorAt >= HOLD_MS
    val live: List<GridPoint> get() = shape ?: smoother.line

    init {
        feed(down, now)
    }

    private fun feed(position: Offset, atMs: Long) {
        val at = position.toInk(side)
        smoother.add(at.x, at.y, atMs)
        raw += position.toGrid(side)
    }

    fun follow(position: Offset, atMs: Long, between: List<HistoricalChange> = emptyList(), straight: Boolean = false) {
        now = atMs
        ruled = ruled || straight && shape == null
        if (ruled) {
            shape = ruledLine(raw.first(), position.toGrid(side))
            return
        }
        if (shape == null) {
            between.forEach { feed(it.position, it.uptimeMillis) }
            feed(position, now)
        }
        if ((position - anchor).getDistance() > slop) {
            anchor = position
            anchorAt = now
            moved = true
            tried = false
        }
    }

    fun snap(): Boolean {
        tried = true
        shape = snapShape(raw)
        return shape != null
    }

    fun finish(): List<GridPoint> = shape ?: smoother.finish()
}

internal data class Press(val change: PointerInputChange, val secondary: Boolean)

internal suspend fun AwaitPointerEventScope.awaitPress(): Press {
    while (true) {
        val event = awaitPointerEvent()
        if (!event.changes.all { it.changedToDown() }) continue
        val down = event.changes.first()
        val secondary = down.type == PointerType.Mouse && !event.buttons.isPrimaryPressed
        if (!secondary || event.buttons.isSecondaryPressed) return Press(down, secondary)
    }
}

internal suspend fun AwaitPointerEventScope.penStroke(down: PointerInputChange, draft: StickerDraft, haptics: Haptics) {
    val lagMs = if (down.type == PointerType.Mouse) MOUSE_LAG_MS else TOUCH_LAG_MS
    val pen = PenLine(down.position, down.uptimeMillis, lagMs, size.width.toFloat(), HoldSlop.toPx())
    fun hold() {
        if (!pen.snap()) return
        draft.line = pen.live
        haptics.play(Haptic.TRIM_SNAPPED)
    }

    draft.line = pen.live
    try {
        while (true) {
            val event = if (pen.holding) withTimeoutOrNull(pen.holdIn) { awaitPointerEvent() } else awaitPointerEvent()
            if (event == null) {
                hold()
                continue
            }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed) return
            change.consume()
            pen.follow(change.position, change.uptimeMillis, change.historical, event.keyboardModifiers.isShiftPressed)
            if (!change.pressed) break
            draft.line = pen.live
            if (pen.heldLongEnough) hold()
        }
    } finally {
        draft.line = null
    }
    draft.addStroke(pen.finish())
}

internal suspend fun AwaitPointerEventScope.eraserStroke(down: PointerInputChange, draft: StickerDraft) {
    val side = size.width.toFloat()
    var erased = draft.erase(down.position.toGrid(side))
    var cancelled = false
    draft.rubbing = true
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            cancelled = change.isConsumed
            change.consume()
            if (cancelled || !change.pressed) break
            erased = draft.erase(change.position.toGrid(side)) || erased
        }
    } finally {
        draft.rubbing = false
        draft.endErase()
    }
    if (cancelled && erased) draft.takeBackErase()
}
