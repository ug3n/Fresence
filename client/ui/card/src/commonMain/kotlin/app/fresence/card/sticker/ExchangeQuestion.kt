package app.fresence.card.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import fresence.content.v1.StickerText

fun questionOf(lines: List<StickerText>): String = lines.joinToString(" ") { it.text.trim() }

fun interface QuestionLobe {
    fun holds(question: String): Boolean
}

@Composable
fun rememberQuestionLobe(): QuestionLobe {
    val pen = rememberMarkPen()
    return remember(pen) { QuestionLobe { !exchangeQuestion(pen.measurer, pen.font, it).hasVisualOverflow } }
}
