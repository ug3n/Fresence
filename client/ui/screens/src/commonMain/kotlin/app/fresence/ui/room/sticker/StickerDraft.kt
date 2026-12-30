package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.sticker.StickerArt
import app.fresence.card.sticker.stickerMark
import app.fresence.model.AccountId
import app.fresence.model.GridPoint
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import app.fresence.model.painted
import app.fresence.model.stickerSize
import app.fresence.model.toWire
import app.fresence.model.unpackStrokes
import app.fresence.ui.platform.StillCamera
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.time.Instant

val MarkerWidths = listOf(8, 14, 28)

// The id and time the agent stamps on sending, counted up front at their longest encoding so the real stamp never
// pushes a full draft over the limit: negative seconds take a 10-byte varint.
private val DraftId = ByteArray(STICKER_ID_BYTES).toByteString()
private val DraftMadeAt = Instant.fromEpochSeconds(-1, 999_999_999).toWire()

enum class StickerTool { PEN, ERASER, TEXT }

private const val UNDO_FINGERS = 2
private const val REDO_FINGERS = 3
private const val WIDTH_STEP = 1 / 16f

class KeptSticker internal constructor(
    val items: List<StickerItem>,
    val typed: String,
    val place: WordsPlace?,
    val paper: Paper,
    val shape: StickerShape,
    val mechanic: Mechanic,
    internal val ask: KeptAsk,
    internal val wordsColor: Int?,
)

private sealed interface UndoStep {
    class Marks(val items: List<StickerItem>) : UndoStep

    class Moved(val from: WordsPlace?) : UndoStep

    class Words(val typed: String, val place: WordsPlace?) : UndoStep
}

data class NoteInFlight(val owner: AccountId, val id: ByteString)

// stack: how many stickers the owner's card holds now, so the flight ends at the tilt the new note gets in the row.
@Stable
class StickerDraft(
    val room: RoomId,
    val owner: AccountId,
    val name: String,
    internal val card: LayoutCoordinates? = null,
    val roomName: String? = null,
    val stack: Int = 0,
    val continued: Continued? = null,
    strokes: List<StickerItem> = emptyList(),
    val inPlace: Boolean = false,
    kept: KeptSticker? = null,
    tool: StickerTool = StickerTool.PEN,
    internal val shots: ShotFiles = deviceShots,
) {
    private val noteId = Random.nextBytes(STICKER_ID_BYTES).toByteString()
    val inFlight get() = NoteInFlight(owner, noteId)
    private val fresh = continued == null && kept == null && !inPlace
    val items = mutableStateListOf<StickerItem>().apply { addAll(strokes) }
    private val history = mutableStateListOf<UndoStep>()
    private val undone = mutableStateListOf<UndoStep>()
    private var typingRun: UndoStep? = null
    private var erasing = false
    private var undoneBeforeErase = emptyList<UndoStep>()
    internal var rubbing by mutableStateOf(false)
    internal var mouse by mutableStateOf<Offset?>(null)
    private var preset by mutableStateOf(Ink.INK_BLACK)
    var ink: Ink
        get() = preset
        set(value) {
            preset = value
            color = null
        }
    var color by mutableStateOf<Int?>(null)
        private set
    private val under = continued?.sticker?.items.orEmpty()
    var paper by mutableStateOf(continued?.sticker?.paper ?: Paper.PAPER_YELLOW)
    var shape by mutableStateOf(continued?.sticker?.shape ?: StickerShape.STICKER_SHAPE_UNSPECIFIED)
    var tool by mutableStateOf(tool)
    var width by mutableStateOf(MarkerWidths[1])
    var full by mutableStateOf(false)
        private set
    var line by mutableStateOf<List<GridPoint>?>(null)
        internal set
    val words = DraftWords({ paper }, { shape })
    var mechanic by mutableStateOf(Mechanic.PLAIN)
        private set
    internal val ask = ExchangeAsk({ paper }, { words.layout }, shots)
    internal var camera: StillCamera? = null
    internal val field = FocusRequester()

    /** The phone editor's keyboard as its user left it: focus and both papers follow it. */
    internal var keyboard by mutableStateOf(false)
    internal var arrival by mutableStateOf({ 0f })
    var flying by mutableStateOf(false)
        internal set
    var kept by mutableStateOf(kept)
        private set

    init {
        if (!inPlace) resume()
    }

    val size: Int get() = stickerSize(sticker())

    val empty: Boolean get() = items.isEmpty() && words.typed.isBlank() && ask.empty

    val canStick: Boolean
        get() = when (mechanic) {
            Mechanic.PLAIN -> hasContent
            Mechanic.EXCHANGE -> ask.ready
        }

    internal fun filmedBy(camera: StillCamera?) = also { it.camera = camera }

    internal fun dealPaper(kinds: List<PaperKind>, random: Random = Random) = also {
        if (!fresh) return@also
        val dealt = kinds.random(random)
        paper = dealt.paper
        shape = dealt.shape
    }

    internal fun mechanics(camera: Boolean): List<Mechanic> = if (camera && continued == null && !inPlace) Mechanic.entries else listOf(Mechanic.PLAIN)

    internal fun step(camera: Boolean) {
        val offered = mechanics(camera)
        mechanic = offered[(offered.indexOf(mechanic) + 1) % offered.size]
        if (keyboard) tool = StickerTool.TEXT
        words.picked = false
        full = false
    }

    fun toStick(): Sticker = when (mechanic) {
        Mechanic.PLAIN -> sticker().copy(id = noteId)
        Mechanic.EXCHANGE -> Sticker(id = noteId, made_at = DraftMadeAt, paper = paper, items = ask.items)
    }

    val canUndo: Boolean get() = history.isNotEmpty()

    val canRedo: Boolean get() = undone.isNotEmpty()

    val hasContent: Boolean get() = items.isNotEmpty() || words.items.isNotEmpty()

    fun sticker(with: List<StickerItem> = items): Sticker {
        val marks = under + with + words.items
        return Sticker(id = DraftId, made_at = DraftMadeAt, paper = paper, shape = shape, items = marks, owner_items = under.size)
    }

    private fun fits(next: List<StickerItem>): Boolean = (stickerSize(sticker(next)) <= STICKER_MAX_BYTES).also { full = !it }

    private fun replace(next: List<StickerItem>) {
        items.clear()
        items.addAll(next)
    }

    private fun commit(next: List<StickerItem>) {
        record(UndoStep.Marks(items.toList()))
        replace(next)
        kept = null
    }

    fun addStroke(points: List<GridPoint>): Boolean {
        if (points.isEmpty() || full) return false
        val stroke = Stroke(width, points)
        val last = items.lastOrNull()
        val merged = last?.strokes?.takeIf { last.ink == ink && last.color == color }?.let(::unpackStrokes)
        val next = if (last != null && merged != null) {
            items.dropLast(1) + last.copy(strokes = packStrokes(merged + stroke))
        } else {
            items + StickerItem(ink = ink, strokes = packStrokes(listOf(stroke))).painted(color)
        }
        if (!fits(next)) return false
        commit(next)
        return true
    }

    fun pickTool(next: StickerTool) {
        tool = next
        keyboard = next == StickerTool.TEXT
        words.picked = false
        full = false
    }

    fun pickInk(next: Ink) {
        if (next == ink && color == null && tool == StickerTool.PEN) {
            width = MarkerWidths.firstOrNull { it > width } ?: MarkerWidths.first()
        } else {
            useInk(next)
        }
    }

    internal fun stepWidth(by: Int) {
        width = widthAt(shareOf(width) + by * WIDTH_STEP)
    }

    internal fun useInk(next: Ink) {
        ink = next
        if (tool == StickerTool.ERASER) tool = StickerTool.PEN
    }

    fun useColor(argb: Int) {
        val pen = StickerItem().painted(argb)
        useInk(pen.ink)
        color = pen.color
    }

    fun useWordsColor(argb: Int?): Boolean {
        val before = words.color
        words.color = StickerItem().painted(argb).color
        full = stickerSize(sticker()) > STICKER_MAX_BYTES
        if (full) words.color = before
        return !full
    }

    fun erase(at: GridPoint): Boolean {
        val next = items.mapNotNull { it.erasedAt(at) }
        if (next == items.toList()) return false
        if (!erasing) {
            undoneBeforeErase = undone.toList()
            record(UndoStep.Marks(items.toList()))
        }
        erasing = true
        replace(next)
        full = false
        return true
    }

    fun endErase() {
        erasing = false
    }

    internal fun keep() {
        keyboard = false
        if (empty) return
        kept = KeptSticker(items.toList(), words.typed, words.place, paper, shape, mechanic, ask.kept(), words.color)
        items.clear()
        words.write("", null)
        words.color = null
        ask.clear()
        history.clear()
        undone.clear()
        full = false
    }

    fun restoreKept() {
        val back = kept ?: return
        kept = null
        words.write(back.typed, back.place)
        words.color = back.wordsColor
        if (back.items.isNotEmpty() && fits(back.items)) commit(back.items)
    }

    private fun resume() {
        val back = kept ?: return
        kept = null
        replace(back.items)
        words.write(back.typed, back.place)
        words.color = back.wordsColor
        paper = back.paper
        shape = back.shape
        mechanic = back.mechanic
        ask.resume(back.ask)
    }

    private fun record(step: UndoStep) {
        history += step
        undone.clear()
    }

    private fun recordTyping(before: String, place: WordsPlace?) {
        val nextWord = before.lastOrNull()?.isWhitespace() == true && words.typed.length > before.length
        if (history.isNotEmpty() && history.last() === typingRun && !nextWord) return undone.clear()
        record(UndoStep.Words(before, place).also { typingRun = it })
    }

    fun undo() {
        undone += play(history.removeLastOrNull() ?: return)
    }

    fun redo() {
        history += play(undone.removeLastOrNull() ?: return)
    }

    internal fun stepBy(fingers: Int): Boolean = when {
        fingers == UNDO_FINGERS && canUndo -> true.also { undo() }
        fingers == REDO_FINGERS && canRedo -> true.also { redo() }
        else -> false
    }

    internal fun takeBackErase() {
        undo()
        undone.clear()
        undone += undoneBeforeErase
    }

    private fun play(step: UndoStep): UndoStep {
        full = false
        return when (step) {
            is UndoStep.Marks -> UndoStep.Marks(items.toList()).also { replace(step.items) }
            is UndoStep.Moved -> UndoStep.Moved(words.place).also { words.place = step.from.takeIf { words.typed.isNotBlank() } }
            is UndoStep.Words -> UndoStep.Words(words.typed, words.place).also { words.write(step.typed, step.place) }
        }
    }

    fun write(text: String): Boolean {
        val before = words.typed
        val place = words.place
        val room = words.hasRoomFor(text)
        if (room) words.write(text, place)
        full = !room || stickerSize(sticker()) > STICKER_MAX_BYTES
        if (full && room && text.length >= before.length) words.write(before, place)
        if (inPlace && words.typed != before) recordTyping(before, place)
        return words.typed == text
    }

    fun carryWords(): WordsCarry? = words.standing()?.let { start -> WordsCarry(words, { record(UndoStep.Moved(it)) }, start) }

    fun removeWords() {
        if (words.typed.isBlank()) return
        record(UndoStep.Words(words.typed, words.place))
        words.write("", null)
        full = false
    }

    internal fun art(of: Mechanic = mechanic): StickerArt = when (of) {
        Mechanic.PLAIN -> StickerArt(paper, sticker().items.mapNotNull(::stickerMark), shape, under.size)
        Mechanic.EXCHANGE -> {
            val face = ExchangeFace(sender = ask.shot?.picture, mine = true, toShoot = ask.shot == null)
            StickerArt(paper, ask.items.mapNotNull(::stickerMark), exchange = face)
        }
    }
}
