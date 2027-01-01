package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.tile.RoundedTile
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.QuestionReply
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_decide
import app.fresence.ui.resources.ask_question_of
import app.fresence.ui.resources.ask_question_previous
import app.fresence.uikit.PagerDots
import app.fresence.uikit.Symbol
import app.fresence.uikit.attempt
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.pagerDotsWidth
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import coil3.compose.AsyncImage
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishOption
import fresence.content.v1.WishQuestion
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.compose.resources.stringResource

internal const val QUESTION_DOTS_TAG = "ask-question-dots"

private const val ACROSS = 2
private val TitleInset = 4.dp
private val TitleLine = 28.dp
private val DotsTouch = 48.dp
private val DotsInset = 12.dp
private val PickedEdge = 4.dp
private val SampleName = Regex("""[a-z0-9_-]+@\d+/[a-z0-9_-]+""")

internal fun questionOptionTag(question: String, option: String) = "ask-option-$question-$option"

internal fun questionDecideTag(question: String) = "ask-decide-$question"

private class Choice(val stub: Stub, val answer: WishAnswer, val tag: String, val sample: ByteString? = null)

/** One question of the agent at a time, its answers sketched as tiles. An own answer is typed in the ask field. */
@Composable
internal fun AskQuestions(state: AskState, asked: AskMiddle.Asked) {
    val now = state.answering(asked)
    val samples by produceState(emptyMap<String, ByteString>(), asked.questions) {
        for (name in asked.questions.flatMap { it.options }.map { it.sample }.distinct()) {
            samplePicture(name)?.let { value = value + (name to it) }
        }
    }
    Box(Modifier.fillMaxWidth()) {
        KeyedContent(now.question, { it?.id }, { swapInPlace(clip = false) }, "ask-question", Modifier.fillMaxWidth()) { question ->
            if (question != null) {
                val reply = if (question.id == now.question?.id) now.reply else QuestionReply()
                Question(question, samples, asked.questions.size, reply, !asked.request.starting) { state.reply(asked, reply.pressed(it)) }
            }
        }
        if (asked.questions.size > 1) {
            Dots(now.at, asked.questions.size, !asked.request.starting) { state.previousQuestion(asked) }
        }
    }
}

private suspend fun samplePicture(name: String): ByteString? {
    if (!SampleName.matches(name)) return null
    return attempt { Res.readBytes("files/samples/$name.webp").toByteString() }.getOrNull()
}

@Composable
private fun BoxScope.Dots(at: Int, count: Int, enabled: Boolean, onPrevious: () -> Unit) {
    val position = animateFloatAsState(at.toFloat(), Motion.settle, label = "ask-question-at")
    val told = stringResource(Res.string.ask_question_of, at + 1, count)
    val previous = stringResource(Res.string.ask_question_previous)
    Hinted(if (at > 0) previous else "", Modifier.align(Alignment.TopEnd).offset(x = DotsInset - TitleInset, y = TitleInset + (TitleLine - DotsTouch) / 2)) {
        Box(
            Modifier.size(pagerDotsWidth(count) + DotsInset * 2, DotsTouch)
                .clip(CircleShape)
                .clickable(enabled && at > 0, previous, Role.Button, onClick = onPrevious)
                .semantics { contentDescription = told }
                .testTag(QUESTION_DOTS_TAG),
            Alignment.Center,
        ) { PagerDots(count, position::value) }
    }
}

@Composable
private fun Question(
    question: WishQuestion,
    samples: Map<String, ByteString>,
    count: Int,
    reply: QuestionReply,
    enabled: Boolean,
    onPress: (WishAnswer) -> Unit,
) {
    val decide = Choice(Stub(stringResource(Res.string.ask_decide), givenIcon = "auto_awesome"), WishAnswer(decide = true), questionDecideTag(question.id))
    val choices = question.options.map { it.choice(question.id, samples[it.sample]) } + decide
    val dots = if (count > 1) pagerDotsWidth(count) + DotsInset else 0.dp
    Column {
        Text(
            question.text,
            Modifier.padding(start = TitleInset, top = TitleInset, end = TitleInset + dots, bottom = 16.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cell = cellSize(maxWidth)
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(TileGap)) {
                for (row in choices.chunked(ACROSS)) {
                    val flat = row.size < ACROSS
                    Row(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                        for (choice in row) {
                            val picked = reply.picked == choice.answer
                            val press = Modifier.selectable(picked, enabled, Role.RadioButton) { onPress(choice.answer) }
                            ChoiceTile(choice, picked, flat, Modifier.place(cell, flat).testTag(choice.tag).clip(RoundedTile).then(press))
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.place(cell: Dp, flat: Boolean) = if (flat) size(span(ACROSS * 2, cell), cell) else size(span(2, cell))

private fun WishOption.choice(question: String, sample: ByteString?) =
    Choice(Stub(label, shows, icon), WishAnswer(option = id), questionOptionTag(question, id), sample)

@Composable
private fun ChoiceTile(choice: Choice, picked: Boolean, flat: Boolean, modifier: Modifier = Modifier) {
    KeyedContent(choice.sample, { it != null }, { swapInPlace() }, "ask-sample", modifier) { sample ->
        if (sample == null) {
            StubChoice(choice.stub, picked, flat, Modifier.fillMaxSize())
        } else {
            Hinted(choice.stub.phrase, Modifier.fillMaxSize()) { Sample(sample, choice.stub.spoken, picked) }
        }
    }
}

@Composable
private fun Sample(picture: ByteString, spoken: String, picked: Boolean) {
    val colors = MaterialTheme.colorScheme
    val encoded = remember(picture) { picture.toByteArray() }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(encoded, spoken, Modifier.fillMaxSize().clip(RoundedTile), contentScale = ContentScale.Crop)
        AnimatedVisibility(picked, Modifier.fillMaxSize(), fadeIn(Motion.swapInOverlap), fadeOut(Motion.swapOut)) {
            Box(Modifier.fillMaxSize().border(PickedEdge, colors.primary, RoundedTile).padding(12.dp), Alignment.TopEnd) {
                Box(Modifier.size(28.dp).background(colors.primary, CircleShape), Alignment.Center) {
                    Symbol("check", size = 18.dp, tint = colors.onPrimary)
                }
            }
        }
    }
}
