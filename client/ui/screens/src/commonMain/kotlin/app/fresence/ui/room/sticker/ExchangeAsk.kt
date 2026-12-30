package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import app.fresence.card.sticker.FittedWords
import app.fresence.card.sticker.QuestionLobe
import app.fresence.card.sticker.WordsLayout
import app.fresence.card.sticker.questionOf
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText

enum class Mechanic { PLAIN, EXCHANGE }

internal class KeptAsk(val question: String, val shot: TakenShot?)

@Stable
internal class ExchangeAsk(private val paper: () -> Paper, private val layout: () -> WordsLayout?, private val files: ShotFiles) {
    var lobe by mutableStateOf<QuestionLobe?>(null)
    var question by mutableStateOf("")
        private set
    var shot by mutableStateOf<TakenShot?>(null)
        private set

    val field = FocusRequester()
    var typing by mutableStateOf(false)

    val empty: Boolean get() = question.isBlank() && shot == null
    val ready: Boolean get() = shot != null && items.isNotEmpty()
    val items: List<StickerItem> get() = lines(question).map { StickerItem(ink = Ink.INK_BLACK, text = it) }

    fun write(text: String): Boolean {
        if (text.length >= question.length && !holds(text)) return false
        question = text
        return true
    }

    suspend fun take(next: TakenShot) {
        val before = shot
        shot = next
        before?.let { discard(it) }
    }

    suspend fun discard(taken: TakenShot) = files.discard(taken.file)

    fun kept(): KeptAsk = KeptAsk(question, shot)

    fun resume(back: KeptAsk) {
        question = back.question
        shot = back.shot
    }

    fun clear() {
        question = ""
        shot = null
    }

    private fun holds(text: String): Boolean {
        if (text.isBlank()) return true
        val readableInOlderApps = fit(text)?.whole != false
        return readableInOlderApps && lobe?.holds(questionOf(lines(text))) != false
    }

    private fun fit(text: String): FittedWords? = layout()?.takeIf { text.isNotBlank() }?.fit(text, paper(), StickerShape.STICKER_SHAPE_UNSPECIFIED)

    private fun lines(text: String): List<StickerText> = fit(text)?.let { layout()?.split(it.text, paper(), StickerShape.STICKER_SHAPE_UNSPECIFIED) }.orEmpty()
}
