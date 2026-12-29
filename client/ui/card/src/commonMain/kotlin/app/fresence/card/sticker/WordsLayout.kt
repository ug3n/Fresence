package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.fresence.model.STICKER_GRID
import fresence.content.v1.Paper
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.math.roundToInt

const val WORDS_TILT = -5
val WordsSizes = 60..600

private const val WORDS_SIZE = 150
private const val SIZE_STEP = 6
private const val LINE_AIR = 0.15f
private const val TILT_SWAY = 0.03f
private const val EDGE = 0.025f
private const val OLDER_READER_EDGE = 2.5f / 250 + 0.015f
private const val WORDS_EDGE = OLDER_READER_EDGE + 0.003f
private const val RESIZE_STEP = 0.92f
private const val PULL_STEPS = 7
private const val WIRE_WIDE = 0.66f
private const val WIRE_HIGH = 0.66f
private const val BALANCE_STEPS = 12
private const val PIECE_SHARE = 0.8f
private const val CARET_SPACE = 0.2f
private val PlainDensity = Density(4f)
private val PlainSquare = Rect(0f, 0f, STICKER_GRID.toFloat(), STICKER_GRID.toFloat())
private val Middle = PlainSquare.center
private val PlainCanvas = stickerCanvas(PlainSquare)

class FittedWords(val text: StickerText, val whole: Boolean)

class WordsCaret(val top: Offset, val bottom: Offset)

interface WordsLayout {
    fun fit(typed: String, paper: Paper, shape: StickerShape): FittedWords

    fun lay(lines: String, centre: Offset, size: Int, tilt: Int, paper: Paper, shape: StickerShape): StickerText

    fun frame(text: StickerText): MarkFrame

    fun caret(text: StickerText?, letters: Int, spaced: Boolean): WordsCaret

    // Releases up to v0.30.2 draw one line of a text, so a sticker carries each line as a text of its own.
    fun split(text: StickerText, paper: Paper, shape: StickerShape): List<StickerText>
}

@Composable
fun rememberWordsLayout(): WordsLayout {
    val pen = rememberMarkPen()
    return remember(pen) { PaperWords(pen) }
}

class PaperWords(private val pen: MarkPen) : WordsLayout {
    override fun fit(typed: String, paper: Paper, shape: StickerShape): FittedWords {
        val words = typed.split(Whitespace).filter { it.isNotEmpty() }
        val safe = wordsSafe(paper, shape)
        val side = PlainCanvas.width
        val line = placed(StickerText(words.joinToString(" ") + "\n", 0, 0, WORDS_SIZE)).layout
        val pieces = pieces(words, line, side)
        val height = line.size.height / side
        val sizes = WORDS_SIZE downTo WordsSizes.first step SIZE_STEP
        sizes.forEach { size ->
            wrap(pieces, size.toFloat() / WORDS_SIZE, height, safe)?.let { held(it, size, safe) }?.let { return FittedWords(it, whole = true) }
        }
        val smallest = WordsSizes.first
        val scale = smallest.toFloat() / WORDS_SIZE
        val widest = widest(safe)
        val broken = pieces.flatMap { it.split(widest * PIECE_SHARE / scale) }
        wrap(broken, scale, height, safe)?.let { held(it, smallest, safe) }?.let { return FittedWords(it, whole = true) }
        val spilt = joinedLines(spill(broken, scale, widest))
        return FittedWords(lay(spilt, Middle, smallest, WORDS_TILT, paper, shape), whole = false)
    }

    override fun lay(lines: String, centre: Offset, size: Int, tilt: Int, paper: Paper, shape: StickerShape): StickerText {
        val safe = wordsSafe(paper, shape)
        val sizes = generateSequence(size) { (it * RESIZE_STEP).toInt() }.takeWhile { it > WordsSizes.first } + WordsSizes.first
        return sizes.firstNotNullOfOrNull { confined(lines, centre, it, tilt, safe).takeIf(::anchored) }
            ?: sizes.firstNotNullOfOrNull { pulled(lines, centre, it, tilt, safe) }
            ?: confined(lines, Middle, WordsSizes.first, tilt, safe)
    }

    private fun pulled(lines: String, centre: Offset, size: Int, tilt: Int, safe: StickerSafe): StickerText? {
        var best = confined(lines, Middle, size, tilt, safe).takeIf(::anchored) ?: return null
        var low = 0f
        var high = 1f
        repeat(PULL_STEPS) {
            val share = (low + high) / 2
            val found = confined(lines, lerp(centre, Middle, share), size, tilt, safe).takeIf(::anchored)
            if (found == null) {
                low = share
            } else {
                best = found
                high = share
            }
        }
        return best
    }

    private fun confined(lines: String, centre: Offset, size: Int, tilt: Int, safe: StickerSafe): StickerText {
        val wanted = standing(lines, centre, size, tilt)
        val placed = placed(wanted)
        val at = placed.centreOn(PlainCanvas)
        val smallest = (WordsSizes.first.toFloat() / size).coerceAtMost(1f)
        val fit = safe.confine(at, ink(placed, size), tilt.toFloat(), WORDS_EDGE, smallest)
        if (fit.scale == 1f && fit.topLeft == at) return wanted
        return standing(lines, onGrid(fit.topLeft), (size * fit.scale).toInt().coerceAtLeast(WordsSizes.first), tilt)
    }

    // The wire holds the corner on the grid: a clamped one no longer says where the words stand.
    private fun anchored(text: StickerText): Boolean = text.x in 1..<STICKER_GRID && text.y in 1..<STICKER_GRID &&
        cut(text, null).all { (_, corner) -> corner.x.roundToInt() in 0..STICKER_GRID && corner.y.roundToInt() in 0..STICKER_GRID }

    override fun split(text: StickerText, paper: Paper, shape: StickerShape): List<StickerText> = cut(text, wordsSafe(paper, shape))
        .map { (line, corner) ->
            line.copy(x = corner.x.roundToInt().coerceIn(0, STICKER_GRID), y = corner.y.roundToInt().coerceIn(0, STICKER_GRID))
        }

    // Each line of the block as a text of its own, with the corner where the block has that line.
    private fun cut(text: StickerText, safe: StickerSafe?): List<Pair<StickerText, Offset>> {
        val block = checkNotNull(PlainDensity.placeWords(text, PlainSquare, pen, safe))
        val size = (text.size * block.scale).toInt().coerceAtLeast(1)
        return text.text.trimEnd('\n').split('\n').withIndex().filter { it.value.isNotBlank() }.map { (row, words) ->
            val line = StickerText(words + "\n", 0, 0, size, text.tilt)
            val alone = placed(line).layout
            val within = Offset(
                block.layout.getLineLeft(row) - alone.getLineLeft(0),
                block.layout.getLineBaseline(row) - alone.firstBaseline,
            )
            line to block.topLeft + within.turned(block.tilt)
        }
    }

    private fun held(lines: List<String>, size: Int, safe: StickerSafe): StickerText? {
        val joined = joinedLines(lines)
        val wanted = standing(joined, Middle, size, WORDS_TILT)
        val placed = placed(wanted)
        val at = placed.centreOn(PlainCanvas)
        val found = safe.nearest(at, ink(placed, size), WORDS_TILT.toFloat(), WORDS_EDGE) ?: return null
        return (if (found == at) wanted else standing(joined, onGrid(found), size, WORDS_TILT)).takeIf(::anchored)
    }

    private fun ink(placed: PlacedWords, size: Int) = placed.lineInk(wordsPx(size, 1f), PlainCanvas.width)

    private fun onGrid(onCanvas: Offset): Offset = PlainCanvas.topLeft + onCanvas * PlainCanvas.width

    private fun standing(lines: String, centre: Offset, size: Int, tilt: Int): StickerText {
        val text = StickerText(lines, 0, 0, size, tilt)
        val box = frame(text).size
        val corner = centre - Offset(box.width / 2, box.height / 2).turned(tilt.toFloat())
        return text.copy(x = corner.x.roundToInt().coerceIn(0, STICKER_GRID), y = corner.y.roundToInt().coerceIn(0, STICKER_GRID))
    }

    override fun frame(text: StickerText): MarkFrame = placed(text).frame

    override fun caret(text: StickerText?, letters: Int, spaced: Boolean): WordsCaret {
        val placed = placed(text ?: standing(joinedLines(listOf("")), Middle, WORDS_SIZE, WORDS_TILT))
        val shown = placed.layout.layoutInput.text.text
        val inked = shown.indices.filterNot { shown[it].isWhitespace() }
        val after = if (letters == 0) 0 else inked.getOrNull(letters - 1)?.plus(1) ?: shown.length
        val cursor = placed.layout.getCursorRect(after)
        val x = cursor.left + if (spaced) cursor.height * CARET_SPACE else 0f
        fun onPaper(y: Float) = placed.topLeft + Offset(x, y).turned(placed.tilt)
        return WordsCaret(onPaper(cursor.top), onPaper(cursor.bottom))
    }

    private fun placed(text: StickerText): PlacedWords = checkNotNull(PlainDensity.placeWords(text, PlainSquare, pen, null))
}

private fun joinedLines(lines: List<String>): String = lines.joinToString("\n", postfix = "\n")

private val Whitespace = Regex("\\s+")

private class Piece(val text: String, val width: Float, val space: Float) {
    fun split(limit: Float): List<Piece> {
        if (width <= limit) return listOf(this)
        val letters = (text.length * limit / width).toInt().coerceAtLeast(2)
        val parts = buildList {
            var from = 0
            while (from < text.length) {
                val to = (from + letters).coerceAtMost(text.length)
                val cut = if (to < text.length && text[to].isLowSurrogate()) to - 1 else to
                add(text.substring(from, cut))
                from = cut
            }
        }
        return parts.mapIndexed { i, part -> Piece(part, width * part.length / text.length, if (i == 0) space else 0f) }
    }
}

private fun pieces(words: List<String>, line: TextLayoutResult, side: Float): List<Piece> {
    var from = 0
    var before = 0f
    return words.map { word ->
        val left = line.getBoundingBox(from).left / side
        val right = line.getBoundingBox(from + word.lastIndex).right / side
        Piece(word, right - left, left - before).also {
            from += word.length + 1
            before = right
        }
    }
}

private fun widest(safe: StickerSafe): Float = (0..100).maxOf { row -> room(safe, row / 100f, row / 100f) }

private fun room(safe: StickerSafe, top: Float, bottom: Float): Float {
    val (left, right) = safe.span(top, bottom)
    return minOf(WIRE_WIDE, 2f * (minOf(0.5f - left, right - 0.5f) - EDGE))
}

private fun wrap(pieces: List<Piece>, scale: Float, fullHeight: Float, safe: StickerSafe): List<String>? {
    val height = fullHeight * scale
    val air = height * LINE_AIR - TILT_SWAY
    return (1..minOf(pieces.size, (WIRE_HIGH / height).toInt())).firstNotNullOfOrNull { count ->
        val rooms = List(count) { i ->
            val top = 0.5f + (i - count / 2f) * height
            room(safe, top + air, top + height - air) / scale
        }
        balanced(pieces, rooms)
    }
}

private fun balanced(pieces: List<Piece>, rooms: List<Float>): List<String>? {
    var best = filled(pieces, rooms)?.takeIf { it.size == rooms.size } ?: return null
    var low = 0f
    var high = rooms.max()
    repeat(BALANCE_STEPS) {
        val cap = (low + high) / 2
        val tighter = filled(pieces, rooms.map { minOf(it, cap) })
        if (tighter == null) {
            low = cap
        } else {
            best = tighter
            high = cap
        }
    }
    return best
}

private fun filled(pieces: List<Piece>, rooms: List<Float>): List<String>? {
    val lines = mutableListOf<String>()
    var next = 0
    for (room in rooms) {
        if (next == pieces.size) break
        val end = lineEnd(pieces, next, room)
        if (end == next) return null
        lines += joined(pieces.subList(next, end))
        next = end
    }
    return lines.takeIf { next == pieces.size }
}

private fun spill(pieces: List<Piece>, scale: Float, widest: Float): List<String> = buildList {
    var next = 0
    while (next < pieces.size) {
        val end = lineEnd(pieces, next, widest / scale).coerceAtLeast(next + 1)
        add(joined(pieces.subList(next, end)))
        next = end
    }
}

private fun lineEnd(pieces: List<Piece>, from: Int, room: Float): Int {
    var width = 0f
    for (i in from until pieces.size) {
        width += pieces[i].width + if (i == from) 0f else pieces[i].space
        if (width > room) return i
    }
    return pieces.size
}

private fun joined(line: List<Piece>): String = line.withIndex().joinToString("") { (i, piece) ->
    if (i > 0 && piece.space > 0f) " ${piece.text}" else piece.text
}
