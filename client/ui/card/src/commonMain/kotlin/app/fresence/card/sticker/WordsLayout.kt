package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
private const val WIRE_WIDE = 0.66f
private const val WIRE_HIGH = 0.66f
private const val BALANCE_STEPS = 12
private const val PIECE_SHARE = 0.8f
private const val CARET_SPACE = 0.2f
private val PlainDensity = Density(4f)
private val PlainSquare = Rect(0f, 0f, STICKER_GRID.toFloat(), STICKER_GRID.toFloat())
private val Middle = PlainSquare.center

class FittedWords(val text: StickerText, val whole: Boolean)

class WordsCaret(val top: Offset, val bottom: Offset)

interface WordsLayout {
    fun fit(typed: String, paper: Paper, shape: StickerShape): FittedWords

    fun lay(lines: String, centre: Offset, size: Int, tilt: Int): StickerText

    fun frame(text: StickerText): MarkFrame

    fun caret(text: StickerText?, letters: Int, spaced: Boolean): WordsCaret
}

@Composable
fun rememberWordsLayout(): WordsLayout {
    val pen = rememberMarkPen()
    return remember(pen) { PaperWords(pen) }
}

internal class PaperWords(private val pen: MarkPen) : WordsLayout {
    override fun fit(typed: String, paper: Paper, shape: StickerShape): FittedWords {
        val words = typed.split(Whitespace).filter { it.isNotEmpty() }
        val safe = checkNotNull(stickerSafe(paper, shape)) { "no silhouette for $paper $shape" }
        val side = stickerCanvas(PlainSquare).width
        val line = placed(StickerText(words.joinToString(" ") + "\n", 0, 0, WORDS_SIZE)).layout
        val pieces = pieces(words, line, side)
        val height = line.size.height / side
        val sizes = WORDS_SIZE downTo WordsSizes.first step SIZE_STEP
        sizes.forEach { size ->
            wrap(pieces, size.toFloat() / WORDS_SIZE, height, safe)?.let { return FittedWords(centred(it, size), whole = true) }
        }
        val smallest = WordsSizes.first
        val scale = smallest.toFloat() / WORDS_SIZE
        val widest = widest(safe)
        val broken = pieces.flatMap { it.split(widest * PIECE_SHARE / scale) }
        wrap(broken, scale, height, safe)?.let { return FittedWords(centred(it, smallest), whole = true) }
        return FittedWords(centred(spill(broken, scale, widest), smallest), whole = false)
    }

    override fun lay(lines: String, centre: Offset, size: Int, tilt: Int): StickerText {
        val text = StickerText(lines, 0, 0, size, tilt)
        val box = frame(text).size
        val corner = centre - Offset(box.width / 2, box.height / 2).turned(tilt.toFloat())
        return text.copy(x = corner.x.roundToInt().coerceIn(0, STICKER_GRID), y = corner.y.roundToInt().coerceIn(0, STICKER_GRID))
    }

    override fun frame(text: StickerText): MarkFrame = placed(text).frame

    override fun caret(text: StickerText?, letters: Int, spaced: Boolean): WordsCaret {
        val placed = placed(text ?: centred(listOf(""), WORDS_SIZE))
        val shown = placed.layout.layoutInput.text.text
        val inked = shown.indices.filterNot { shown[it].isWhitespace() }
        val after = if (letters == 0) 0 else inked.getOrNull(letters - 1)?.plus(1) ?: shown.length
        val cursor = placed.layout.getCursorRect(after)
        val x = cursor.left + if (spaced) cursor.height * CARET_SPACE else 0f
        fun onPaper(y: Float) = placed.topLeft + Offset(x, y).turned(placed.tilt)
        return WordsCaret(onPaper(cursor.top), onPaper(cursor.bottom))
    }

    private fun placed(text: StickerText): PlacedWords = checkNotNull(PlainDensity.placeWords(text, PlainSquare, pen, null))

    private fun centred(lines: List<String>, size: Int) = lay(lines.joinToString("\n", postfix = "\n"), Middle, size, WORDS_TILT)
}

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
