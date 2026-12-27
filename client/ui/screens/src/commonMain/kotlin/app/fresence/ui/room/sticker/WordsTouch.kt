package app.fresence.ui.room.sticker

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.MarkFrame
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.turned
import app.fresence.model.STICKER_GRID
import app.fresence.uikit.cancelledUp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

internal val KnobSide = 26.dp
internal val FrameAir = 8.dp
private val KnobReach = 24.dp
private val Middle = Offset(STICKER_GRID / 2f, STICKER_GRID / 2f)

internal enum class PaperSpot { REMOVE, KNOB, WORDS, PAPER, OUTSIDE }

internal fun paperUnit(side: Float): Float = side * (1f - 2f * STICKER_INSET) / STICKER_GRID

internal class PaperTouch(paper: Rect, density: Density) {
    private val side = paper.width
    private val centre = paper.center
    val unit = paperUnit(side).coerceAtLeast(Float.MIN_VALUE)
    private val air = with(density) { FrameAir.toPx() } / unit
    private val knob = with(density) { KnobSide.toPx() } / 2f / unit
    private val reach = with(density) { KnobReach.toPx() } / unit

    fun grid(at: Offset): Offset = (at - centre) / unit + Middle

    fun px(at: Offset): Offset = (at - Middle) * unit + centre

    fun framed(frame: MarkFrame): Size = Size(frame.size.width + 2 * air, frame.size.height + 2 * air)

    fun removeAt(frame: MarkFrame): Offset = corner(frame, -1f)

    fun knobAt(frame: MarkFrame): Offset = corner(frame, 1f)

    private fun corner(frame: MarkFrame, sign: Float): Offset {
        val box = framed(frame)
        return frame.center + (Offset(box.width, box.height) * (sign / 2)).turned(frame.tilt)
    }

    fun spot(words: DraftWords, at: Offset): PaperSpot {
        val frame = words.frame
        val inside = frame?.contains(at, air) == true
        val grip = if (inside) knob else reach
        return when {
            frame != null && words.picked && (at - knobAt(frame)).getDistance() <= grip -> PaperSpot.KNOB
            frame != null && words.picked && (at - removeAt(frame)).getDistance() <= grip -> PaperSpot.REMOVE
            inside -> PaperSpot.WORDS
            (at - Middle).let { maxOf(abs(it.x), abs(it.y)) } * unit <= side / 2 -> PaperSpot.PAPER
            else -> PaperSpot.OUTSIDE
        }
    }
}

internal suspend fun AwaitPointerEventScope.touchWords(draft: StickerDraft, touch: PaperTouch, onTap: (PaperSpot) -> Unit) {
    val down = awaitFirstDown()
    down.consume()
    val spot = touch.spot(draft.words, touch.grid(down.position))
    val grip = WordsGrip(draft, touch, spot, viewConfiguration.touchSlop / touch.unit)
    grip.rest(listOf(down))
    try {
        while (true) {
            val changes = awaitPointerEvent().changes
            if (changes.any { it.cancelledUp }) return
            val fingers = changes.filter { it.pressed }.take(2)
            if (fingers.isEmpty()) {
                if (grip.release()) onTap(spot)
                return
            }
            grip.follow(fingers)
            changes.forEach { it.consume() }
        }
    } finally {
        grip.drop()
    }
}

private class WordsGrip(private val draft: StickerDraft, private val touch: PaperTouch, private val spot: PaperSpot, private val slop: Float) {
    private var carry: WordsCarry? = null
    private var tapped = true
    private var base: WordsPlace? = null
    private var from: Map<PointerId, Offset> = emptyMap()

    private fun places(fingers: List<PointerInputChange>) = fingers.associate { it.id to touch.grid(it.position) }

    fun rest(fingers: List<PointerInputChange>) {
        base = draft.words.standing()
        from = places(fingers)
        if (from.size > 1) tapped = false
    }

    fun follow(fingers: List<PointerInputChange>) {
        val now = places(fingers)
        if (now.keys != from.keys) return rest(fingers)
        val held = carry
        if (held != null) {
            base?.let { held.to(follow(it, now)) }
        } else if (now.any { (id, at) -> (at - from.getValue(id)).getDistance() > slop }) {
            tapped = false
            take(fingers)
        }
    }

    private fun take(fingers: List<PointerInputChange>) {
        if (fingers.size < 2 && spot != PaperSpot.WORDS && spot != PaperSpot.KNOB) return
        carry = draft.carryWords() ?: return
        draft.words.picked = true
        rest(fingers)
    }

    private fun follow(start: WordsPlace, now: Map<PointerId, Offset>): WordsPlace {
        val old = from.values.toList()
        val new = from.keys.map(now::getValue)
        return when {
            old.size > 1 -> {
                val pivot = (old[0] + old[1]) / 2f
                val by = (new[0] + new[1]) / 2f - pivot
                start.spun(pivot, by, old[1] - old[0], new[1] - new[0])
            }
            spot == PaperSpot.KNOB -> start.spun(start.centre, Offset.Zero, old[0] - start.centre, new[0] - start.centre)
            else -> start.moved(new[0] - old[0])
        }
    }

    fun release(): Boolean {
        carry?.end(cancelled = false)
        return tapped
    }

    fun drop() {
        carry?.end(cancelled = true)
    }
}

private fun WordsPlace.spun(pivot: Offset, by: Offset, before: Offset, after: Offset): WordsPlace {
    val turn = (atan2(after.y, after.x) - atan2(before.y, before.x)) * 180f / PI.toFloat()
    return transformed(pivot, by, turn, after.getDistance() / before.getDistance().coerceAtLeast(1f))
}
