package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextLayoutResult
import fresence.content.v1.Ink
import fresence.content.v1.Paper

private const val PROMPT_TEXT = 0.06f
private const val PROMPT_TINT = 0.6f
private const val CARET_WIDE = 0.007f
private const val CARET_GAP = 0.02f
private const val SPACE_OF_LINE = 0.25f

/**
 * What a question being written adds over the face's lobe: the [prompt] while there are no words, and a caret before
 * the prompt or after the words. [question] is the text the face draws, so the caret stands where its last line ends.
 */
@Composable
fun exchangeAskMarks(paper: Paper, question: String, prompt: String, typing: Boolean, spaced: Boolean, blink: () -> Float): DrawScope.(Rect) -> Unit {
    val pen = rememberMarkPen()
    val ink = paperInk(Ink.INK_BLACK, paper)
    val empty = question.isBlank()
    val layout = remember(pen, question, prompt) {
        if (empty) exchangeQuestion(pen.measurer, pen.font, prompt, PROMPT_TEXT) else exchangeQuestion(pen.measurer, pen.font, question)
    }
    return {
        if (empty) inLobe(layout, ink, PROMPT_TINT)
        if (empty || typing) {
            val (top, bottom) = if (empty) layout.caretBefore() else layout.caretAfter(question.length, spaced)
            scale(size.width / SHEET, Offset.Zero) {
                drawLine(ink, top, bottom, CARET_WIDE * SHEET, alpha = blink())
            }
        }
    }
}

private fun TextLayoutResult.origin(): Offset = ExchangeAskCentre * SHEET - Offset(size.width / 2f, size.height / 2f)

private fun TextLayoutResult.caretBefore(): Pair<Offset, Offset> {
    val line = size.height.toFloat() / lineCount
    val x = origin().x + (0 until lineCount).minOf { getLineLeft(it) } - CARET_GAP * SHEET
    val middle = ExchangeAskCentre.y * SHEET
    return Offset(x, middle - line / 2) to Offset(x, middle + line / 2)
}

private fun TextLayoutResult.caretAfter(at: Int, spaced: Boolean): Pair<Offset, Offset> {
    val caret = getCursorRect(at.coerceAtMost(layoutInput.text.length))
    val x = caret.left + if (spaced) caret.height * SPACE_OF_LINE else 0f
    return origin() + Offset(x, caret.top) to origin() + Offset(x, caret.bottom)
}
