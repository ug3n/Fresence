package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.dp
import app.fresence.model.GridPoint
import app.fresence.model.MOUSE_SMOOTHING
import app.fresence.model.StrokeSmoother
import app.fresence.model.TOUCH_SMOOTHING
import app.fresence.model.snapShape
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.cancelledUp

private const val HOLD_MS = 500L
private val HoldSlop = 6.dp

private class PenLine(down: PointerInputChange, private val side: Float, private val slop: Float) {
    private val smoother = StrokeSmoother(if (down.type == PointerType.Mouse) MOUSE_SMOOTHING else TOUCH_SMOOTHING)
    private val raw = mutableListOf<GridPoint>()
    private var anchor = down.position
    private var anchorAt = down.uptimeMillis
    private var now = down.uptimeMillis
    private var moved = false
    private var tried = false
    var shape: List<GridPoint>? = null
        private set

    val holding: Boolean get() = moved && !tried
    val holdIn: Long get() = (anchorAt + HOLD_MS - now).coerceAtLeast(1)
    val heldLongEnough: Boolean get() = holding && now - anchorAt >= HOLD_MS
    val live: List<GridPoint> get() = shape ?: smoother.line

    init {
        feed(down.position)
    }

    private fun feed(position: Offset) {
        val at = position.toInk(side)
        smoother.add(at.x, at.y)
        raw += position.toGrid(side)
    }

    fun follow(change: PointerInputChange) {
        now = change.uptimeMillis
        if (shape == null) {
            change.historical.forEach { feed(it.position) }
            feed(change.position)
        }
        if ((change.position - anchor).getDistance() > slop) {
            anchor = change.position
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

internal suspend fun AwaitPointerEventScope.penStroke(down: PointerInputChange, draft: StickerDraft, haptics: Haptics) {
    val pen = PenLine(down, size.width.toFloat(), HoldSlop.toPx())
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
            if (change.cancelledUp) return
            change.consume()
            pen.follow(change)
            if (!change.pressed) break
            if (pen.shape == null) draft.line = pen.live
            if (pen.heldLongEnough) hold()
        }
    } finally {
        draft.line = null
    }
    draft.addStroke(pen.finish())
}
