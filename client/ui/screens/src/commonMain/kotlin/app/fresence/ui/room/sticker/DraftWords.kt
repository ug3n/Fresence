package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.fresence.card.sticker.MarkFrame
import app.fresence.card.sticker.WordsCaret
import app.fresence.card.sticker.WordsLayout
import app.fresence.card.sticker.WordsSizes
import app.fresence.card.sticker.turned
import app.fresence.model.STICKER_GRID
import app.fresence.model.painted
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.math.abs
import kotlin.math.roundToInt

private const val SNAP_DEGREES = 4f
private const val FULL_TURN = 360f
private const val REACH = STICKER_GRID * 0.4f
private val PaperMiddle = Offset(STICKER_GRID / 2f, STICKER_GRID / 2f)

data class WordsPlace(val centre: Offset, val size: Float, val tilt: Float) {
    fun moved(by: Offset): WordsPlace = copy(centre = onPaper(centre + by))

    fun transformed(pivot: Offset, by: Offset, turn: Float, zoom: Float): WordsPlace {
        val next = (size * zoom).coerceIn(WordsSizes.first.toFloat(), WordsSizes.last.toFloat())
        val arm = (centre - pivot).turned(turn) * (next / size)
        return WordsPlace(onPaper(pivot + by + arm), next, snapped(tilt + turn))
    }
}

private fun onPaper(centre: Offset): Offset {
    val out = centre - PaperMiddle
    val far = out.getDistance()
    return if (far <= REACH) centre else PaperMiddle + out * (REACH / far)
}

private fun snapped(degrees: Float): Float {
    val turn = degrees - FULL_TURN * (degrees / FULL_TURN).roundToInt()
    return if (abs(turn) <= SNAP_DEGREES) 0f else turn
}

@Stable
class DraftWords internal constructor(private val paper: () -> Paper, private val shape: () -> StickerShape) {
    var layout by mutableStateOf<WordsLayout?>(null)
    var picked by mutableStateOf(false)
    var typed by mutableStateOf("")
        private set
    var place by mutableStateOf<WordsPlace?>(null)
        internal set
    var color by mutableStateOf<Int?>(null)
        internal set

    private val fitted by derivedStateOf { fit(typed) }

    val laid: StickerText? by derivedStateOf {
        val fit = fitted?.text ?: return@derivedStateOf null
        place?.let { layout?.lay(fit.text, it.centre, it.size.roundToInt(), it.tilt.roundToInt(), paper(), shape()) } ?: fit
    }

    val frame: MarkFrame? by derivedStateOf { laid?.let { layout?.frame(it) } }

    internal val items: List<StickerItem> by derivedStateOf {
        val lines = laid?.let { layout?.split(it, paper(), shape()) }.orEmpty()
        lines.map { StickerItem(ink = Ink.INK_BLACK, text = it).painted(color) }
    }

    private fun fit(text: String) = layout?.takeIf { text.isNotBlank() }?.fit(text, paper(), shape())

    internal fun hasRoomFor(text: String): Boolean = text.length < typed.length || fit(text)?.whole != false

    internal fun write(text: String, at: WordsPlace?) {
        typed = text
        place = at.takeIf { text.isNotBlank() }
        picked = false
    }

    internal fun caret(at: Int): WordsCaret? {
        val before = typed.take(at)
        return layout?.caret(laid, before.count { !it.isWhitespace() }, spaced = laid != null && before.lastOrNull()?.isWhitespace() == true)
    }

    internal fun standing(): WordsPlace? = frame?.let { box -> laid?.let { WordsPlace(box.center, it.size.toFloat(), box.tilt) } }
}

class WordsCarry internal constructor(private val words: DraftWords, private val onMoved: (WordsPlace?) -> Unit, val start: WordsPlace) {
    private val before = words.place
    private var live = true

    fun to(next: WordsPlace) {
        if (live) words.place = next
    }

    fun end(cancelled: Boolean) {
        if (!live) return
        live = false
        if (cancelled) {
            words.place = before
        } else if (words.place != before) {
            onMoved(before)
        }
    }
}
