package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import app.fresence.card.sticker.StickerArt
import app.fresence.card.sticker.stickerLook
import app.fresence.card.sticker.stickerMark
import app.fresence.model.AccountId
import app.fresence.model.GridPoint
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import app.fresence.model.stickerSize
import app.fresence.model.toWire
import app.fresence.model.unpackStrokes
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import kotlin.time.Instant

val MarkerWidths = listOf(8, 14, 28)
internal const val TEXT_LINE = 150
private const val TEXT_TILTS = 4

// The id and time the agent stamps on sending, counted up front at their longest encoding so the real stamp never
// pushes a full draft over the limit: negative seconds take a 10-byte varint.
private val DraftId = ByteArray(STICKER_ID_BYTES).toByteString()
private val DraftMadeAt = Instant.fromEpochSeconds(-1, 999_999_999).toWire()

enum class StickerTool { PEN, ERASER, TEXT }

class TextDraft(val at: GridPoint, val text: String)

class KeptSticker(val items: List<StickerItem>, val typed: String, val place: WordsPlace?, val paper: Paper, val shape: StickerShape)

private sealed interface UndoStep {
    class Marks(val items: List<StickerItem>) : UndoStep

    class Moved(val from: WordsPlace?) : UndoStep

    class Removed(val typed: String, val place: WordsPlace?) : UndoStep
}

// stack: how many stickers the owner's card holds now, so the flight ends at the tilt the new note gets in the row.
@Stable
class StickerDraft(
    val room: RoomId,
    val owner: AccountId,
    val name: String,
    internal val card: LayoutCoordinates? = null,
    val roomName: String? = null,
    val stack: Int = 0,
    stage: StickerStage = StickerStage.EDITOR,
    internal val flow: List<StickerItem> = emptyList(),
    strokes: List<StickerItem> = emptyList(),
    val textTool: Boolean = true,
    val inPlace: Boolean = false,
    kept: KeptSticker? = null,
    tool: StickerTool = StickerTool.PEN,
) {
    val items = mutableStateListOf<StickerItem>().apply { addAll(strokes) }
    val handoff = StickerHandoff(stage)
    private val history = mutableStateListOf<UndoStep>()
    private var erasing = false
    var ink by mutableStateOf(Ink.INK_BLACK)
    var paper by mutableStateOf(Paper.PAPER_YELLOW)
    var shape by mutableStateOf(StickerShape.STICKER_SHAPE_UNSPECIFIED)
    var tool by mutableStateOf(tool)
    var width by mutableStateOf(MarkerWidths[1])
    var full by mutableStateOf(false)
        private set
    var line by mutableStateOf<List<GridPoint>?>(null)
        internal set
    var typing by mutableStateOf<TextDraft?>(null)
    val words = DraftWords { stickerLook(paper, shape) }
    internal val field = FocusRequester()
    var flying by mutableStateOf(false)
        internal set
    var kept by mutableStateOf(kept)
        private set

    init {
        if (!inPlace) resume()
    }

    val size: Int get() = stickerSize(sticker())

    val empty: Boolean get() = items.isEmpty() && words.typed.isBlank()

    val canUndo: Boolean get() = history.isNotEmpty()

    val hasContent: Boolean get() = items.isNotEmpty() || words.item != null || flow.isNotEmpty() || typing?.text?.isNotBlank() == true

    fun sticker(with: List<StickerItem> = items): Sticker {
        val marks = flow + with + listOfNotNull(words.item)
        return Sticker(id = DraftId, made_at = DraftMadeAt, paper = paper, shape = shape, items = marks)
    }

    private fun fits(next: List<StickerItem>): Boolean = (stickerSize(sticker(next)) <= STICKER_MAX_BYTES).also { full = !it }

    private fun replace(next: List<StickerItem>) {
        items.clear()
        items.addAll(next)
    }

    private fun commit(next: List<StickerItem>) {
        history += UndoStep.Marks(items.toList())
        replace(next)
        kept = null
    }

    fun addStroke(points: List<GridPoint>): Boolean {
        if (points.isEmpty() || full) return false
        val stroke = Stroke(width, points)
        val last = items.lastOrNull()
        val merged = last?.strokes?.takeIf { last.ink == ink }?.let(::unpackStrokes)
        val next = if (last != null && merged != null) {
            items.dropLast(1) + last.copy(strokes = packStrokes(merged + stroke))
        } else {
            items + StickerItem(ink = ink, strokes = packStrokes(listOf(stroke)))
        }
        if (!fits(next)) return false
        commit(next)
        return true
    }

    fun commitText(): Boolean {
        val draft = typing ?: return false
        typing = null
        if (draft.text.isBlank() || full) return false
        val tilt = (items.size % TEXT_TILTS) * 2 - TEXT_TILTS / 2
        val item = StickerItem(ink = ink, text = StickerText(draft.text.trim(), draft.at.x, draft.at.y, TEXT_LINE, tilt))
        if (!fits(items + item)) return false
        commit(items + item)
        return true
    }

    fun settle(): Boolean = commitText() || hasContent

    fun pickTool(next: StickerTool) {
        if (next != StickerTool.TEXT) commitText()
        tool = next
        words.picked = false
        full = false
    }

    fun pickInk(next: Ink) {
        if (next == ink && tool == StickerTool.PEN) {
            width = MarkerWidths[(MarkerWidths.indexOf(width) + 1) % MarkerWidths.size]
        } else {
            useInk(next)
        }
    }

    internal fun useInk(next: Ink) {
        ink = next
        if (tool == StickerTool.ERASER) tool = StickerTool.PEN
    }

    fun erase(at: GridPoint): Boolean {
        val next = items.mapNotNull { it.erasedAt(at) }
        if (next == items.toList()) return false
        if (!erasing) history += UndoStep.Marks(items.toList())
        erasing = true
        replace(next)
        full = false
        return true
    }

    fun endErase() {
        erasing = false
    }

    internal fun keep() {
        commitText()
        if (empty) return
        kept = KeptSticker(items.toList(), words.typed, words.place, paper, shape)
        items.clear()
        words.write("", null)
        history.clear()
        full = false
    }

    fun restoreKept() {
        val back = kept?.items.orEmpty()
        kept = null
        if (back.isNotEmpty() && fits(back)) commit(back)
    }

    private fun resume() {
        val back = kept ?: return
        kept = null
        replace(back.items)
        words.write(back.typed, back.place)
        paper = back.paper
        shape = back.shape
    }

    fun undo() {
        when (val step = history.removeLastOrNull() ?: return) {
            is UndoStep.Marks -> replace(step.items)
            is UndoStep.Moved -> words.place = step.from.takeIf { words.typed.isNotBlank() }
            is UndoStep.Removed -> words.write(step.typed, step.place)
        }
        full = false
    }

    fun write(text: String): Boolean {
        val before = words.typed
        val place = words.place
        val room = words.hasRoomFor(text)
        if (room) words.write(text, place)
        full = !room || stickerSize(sticker()) > STICKER_MAX_BYTES
        if (full && room && text.length >= before.length) words.write(before, place)
        return words.typed == text
    }

    fun carryWords(): WordsCarry? = words.standing()?.let { start -> WordsCarry(words, { history += UndoStep.Moved(it) }, start) }

    fun removeWords() {
        if (words.typed.isBlank()) return
        history += UndoStep.Removed(words.typed, words.place)
        words.write("", null)
        full = false
    }

    internal fun art(): StickerArt {
        val typed = typing?.takeIf { it.text.isNotBlank() }?.let { StickerItem(ink = ink, text = StickerText(it.text, it.at.x, it.at.y, TEXT_LINE, 0)) }
        return StickerArt(paper, (flow + items + listOfNotNull(typed, words.item)).mapNotNull(::stickerMark), shape)
    }
}
