package app.fresence.ui.editor.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.QuestionReply
import app.fresence.ui.factory.WISH_CHARS
import app.fresence.ui.factory.starter
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_decide
import app.fresence.ui.resources.ask_own_answer
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.theme.sheetSurface
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishQuestion
import org.jetbrains.compose.resources.stringResource

private val ChipHeight = 48.dp
private val FieldShape = RoundedCornerShape(24.dp)
private const val CHIP_ALPHA = 0.12f
private const val FIELD_ALPHA = 0.06f

internal fun questionOptionTag(question: String, option: String) = "ask-option-$question-$option"

internal fun questionDecideTag(question: String) = "ask-decide-$question"

internal fun questionWordsTag(question: String) = "ask-words-$question"

/** The questions of the agent, each with its options, "Decide yourself" and a field for an own answer. */
@Composable
internal fun AskQuestions(state: AskState, asked: AskMiddle.Asked) {
    val request = asked.request
    val replies = state.replies[request.id].orEmpty()
    val drawers by state.agents.drawers.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val enter = {
        if (!request.starting && state.answersAll(request.id, asked.questions)) {
            state.answerQuestions(request.id, drawers.starter()?.id)
        } else {
            focus.clearFocus()
        }
    }
    Column(Modifier.fillMaxWidth().padding(8.dp), Arrangement.spacedBy(24.dp)) {
        for (question in asked.questions) {
            val reply = replies[question.id] ?: QuestionReply()
            Question(question, reply, !request.starting, enter) { state.reply(request.id, question.id, it) }
        }
    }
}

@Composable
private fun Question(question: WishQuestion, reply: QuestionReply, enabled: Boolean, onEnter: () -> Unit, onReply: (QuestionReply) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(question.text, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in question.options) {
                val picked = reply.picked?.option == option.id
                Chip(option.label, picked, enabled, questionOptionTag(question.id, option.id)) {
                    onReply(reply.copy(picked = if (picked) null else WishAnswer(option = option.id)))
                }
            }
            val decides = reply.picked?.decide == true
            Chip(stringResource(Res.string.ask_decide), decides, enabled, questionDecideTag(question.id)) {
                onReply(reply.copy(picked = if (decides) null else WishAnswer(decide = true)))
            }
        }
        OwnAnswer(reply, enabled, questionWordsTag(question.id), onEnter) { onReply(QuestionReply(words = it.take(WISH_CHARS))) }
    }
}

@Composable
private fun Chip(label: String, picked: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill = if (picked) colors.onSurface else colors.onSurface.copy(alpha = CHIP_ALPHA)
    Box(
        Modifier.heightIn(min = ChipHeight).clip(FieldShape).background(fill)
            .selectable(picked, enabled, Role.RadioButton, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        Alignment.Center,
    ) {
        Text(label, color = if (picked) colors.sheetSurface else colors.onSurface, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun OwnAnswer(reply: QuestionReply, enabled: Boolean, tag: String, onEnter: () -> Unit, onType: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hint = stringResource(Res.string.ask_own_answer)
    val answers = reply.picked == null && reply.words.isNotBlank()
    val ink = if (reply.picked == null) colors.onSurface else colors.onSurfaceVariant
    BasicTextField(
        value = reply.words,
        onValueChange = onType,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = hint }.sendOnEnter(onEnter),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onEnter() }),
        cursorBrush = SolidColor(colors.primary),
        maxLines = 3,
        decorationBox = { field ->
            Box(
                Modifier.heightIn(min = ChipHeight).clip(FieldShape)
                    .background(colors.onSurface.copy(alpha = if (answers) CHIP_ALPHA else FIELD_ALPHA))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                Alignment.CenterStart,
            ) {
                if (reply.words.isEmpty()) Text(hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                field()
            }
        },
    )
}
