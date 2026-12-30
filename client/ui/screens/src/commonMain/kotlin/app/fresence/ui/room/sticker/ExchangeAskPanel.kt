package app.fresence.ui.room.sticker

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.exchangeAskMarks
import app.fresence.card.sticker.questionOf
import app.fresence.card.sticker.rememberQuestionLobe
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.ui.layer.OnKeyboardClose
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.exchange_ask_how
import app.fresence.ui.resources.exchange_ask_needs_camera
import app.fresence.ui.resources.exchange_ask_own
import app.fresence.ui.resources.exchange_ask_prompt
import app.fresence.ui.resources.exchange_ask_shoot
import app.fresence.ui.resources.exchange_ask_up_to
import app.fresence.ui.resources.exchange_ask_where
import app.fresence.ui.resources.exchange_retake
import app.fresence.ui.resources.sticker_stick
import app.fresence.ui.resources.sticker_stick_back
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

const val ASK_FIELD_TAG = "exchange-ask-field"
const val ASK_PAPER_TAG = "exchange-ask-paper"

private const val CHIPS_IN_ROW = 2
private val ChipHeight = 48.dp
private val ChipGap = 8.dp
private val ChipPadding = 12.dp
private val ButtonIcon = 20.dp
private val ReadyQuestions = listOf(
    Res.string.exchange_ask_where,
    Res.string.exchange_ask_up_to,
    Res.string.exchange_ask_how,
)

@Composable
internal fun ExchangeAskPanel(draft: StickerDraft, refused: Boolean, papered: Boolean, placed: (LayoutCoordinates) -> Unit, modifier: Modifier = Modifier) {
    val layout = rememberWordsLayout()
    val lobe = rememberQuestionLobe()
    SideEffect {
        draft.words.layout = layout
        draft.ask.lobe = lobe
    }
    Box(modifier, Alignment.BottomCenter) {
        AskField(draft.ask, Modifier.align(Alignment.Center))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CameraNeeded(refused, Modifier.weight(1f, fill = false))
            AskPaper(draft, papered, placed)
        }
    }
}

@Composable
private fun CameraNeeded(refused: Boolean, modifier: Modifier = Modifier) {
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(refused, modifier, enter = fadeIn(spec), exit = fadeOut(spec)) {
        Text(
            stringResource(Res.string.exchange_ask_needs_camera),
            Modifier.fillMaxWidth().padding(PaperMargin),
            color = OnVeil,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun AskPaper(draft: StickerDraft, papered: Boolean, placed: (LayoutCoordinates) -> Unit) {
    val ask = draft.ask
    val keyboard = LocalSoftwareKeyboardController.current
    val own = stringResource(Res.string.exchange_ask_own)
    Box(
        Modifier.paperSlot().onGloballyPositioned(placed)
            .pressable(role = null, hover = false, indication = null) {
                ask.field.requestFocus()
                keyboard?.show()
            }.semantics { contentDescription = own }.testTag(ASK_PAPER_TAG),
    ) {
        if (papered) StickerPaper(draft.art(Mechanic.EXCHANGE), Modifier.matchParentSize(), extra = askMarks(draft))
    }
}

@Composable
internal fun askMarks(draft: StickerDraft): DrawScope.(Rect) -> Unit {
    val ask = draft.ask
    val blink = caretBlink()
    val prompt = stringResource(Res.string.exchange_ask_prompt, draft.name)
    val question = questionOf(ask.items.mapNotNull { it.text })
    return exchangeAskMarks(draft.paper, question, prompt, ask.typing, ask.question.endsWith(' ')) { blink.value }
}

/** Never seen: the words and the caret are drawn on the sticker. */
@Composable
private fun AskField(ask: ExchangeAsk, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var value by remember { mutableStateOf(TextFieldValue()) }
    val shown = value.takeIf { it.text == ask.question } ?: TextFieldValue(ask.question, TextRange(ask.question.length))
    DisposableEffect(ask) { onDispose { ask.typing = false } }
    if (ask.typing) OnKeyboardClose { focus.clearFocus() }
    BasicTextField(
        value = shown,
        onValueChange = { if (it.text == ask.question || ask.write(it.text)) value = it },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = leaveOnDone(),
        modifier = modifier.size(1.dp).alpha(0f).focusRequester(ask.field).onFocusChanged { ask.typing = it.isFocused }.testTag(ASK_FIELD_TAG),
    )
}

@Composable
internal fun AskQuestions(ask: ExchangeAsk, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val ready = ReadyQuestions.map { stringResource(it) }
    val own = ask.question.isNotBlank() && ask.question !in ready
    val motion = MaterialTheme.motionScheme
    val pick = { question: String ->
        ask.write(question)
        focus.clearFocus()
    }
    Column(modifier.fillMaxWidth()) {
        ChipRow(ready.take(CHIPS_IN_ROW), ask.question, pick)
        AnimatedVisibility(
            !ask.typing,
            enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(motion.fastEffectsSpec()),
            exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(motion.fastEffectsSpec()),
        ) {
            Box(Modifier.padding(top = ChipGap)) {
                EvenRow {
                    val last = ready.last()
                    QuestionChip(last, last == ask.question, { pick(last) })
                    QuestionChip(stringResource(Res.string.exchange_ask_own), own, {
                        if (!own) ask.write("")
                        ask.field.requestFocus()
                        keyboard?.show()
                    }, symbol = "keyboard")
                }
            }
        }
    }
}

@Composable
private fun ChipRow(questions: List<String>, picked: String, onPick: (String) -> Unit) {
    EvenRow { questions.forEach { QuestionChip(it, it == picked, { onPick(it) }) } }
}

/** Fills the width, sharing what the chips leave of it equally between them. Chips too wide to stand side by side stack. */
@Composable
private fun EvenRow(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { chips, constraints ->
        val gap = ChipGap.roundToPx()
        val room = constraints.maxWidth - gap * (chips.size - 1)
        val height = ChipHeight.roundToPx()
        val wanted = chips.map { it.maxIntrinsicWidth(height) }
        val spare = (room - wanted.sum()) / chips.size
        val stacked = spare < 0
        val widths = if (stacked) wanted.map { constraints.maxWidth } else wanted.map { it + spare }
        val placed = chips.zip(widths) { chip, width -> chip.measure(constraints.copy(minWidth = width, maxWidth = width)) }
        val tall = if (stacked) placed.sumOf { it.height } + gap * (placed.size - 1) else placed.maxOf { it.height }
        layout(constraints.maxWidth, tall) {
            var x = 0
            var y = 0
            placed.forEach {
                it.placeRelative(x, y)
                if (stacked) y += it.height + gap else x += it.width + gap
            }
        }
    }
}

@Composable
private fun QuestionChip(text: String, picked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, symbol: String? = null) {
    val colors = MaterialTheme.colorScheme
    val container = if (picked) colors.secondary else colors.surfaceBright
    val content = if (picked) colors.onSecondary else colors.onSurface
    Button(
        onClick = onClick,
        modifier = modifier.height(ChipHeight).semantics { selected = picked },
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(container, content),
        contentPadding = PaddingValues(horizontal = ChipPadding),
    ) {
        if (symbol != null) {
            Symbol(symbol, size = ButtonIcon)
            Spacer(Modifier.width(ChipGap))
        }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun labelWidth(label: String): Dp {
    val measured = rememberTextMeasurer().measure(label, MaterialTheme.typography.labelLarge)
    return with(LocalDensity.current) { measured.size.width.toDp() }
}

@Composable
internal fun widestModeAction(draft: StickerDraft): Dp {
    val direction = LocalLayoutDirection.current
    val padding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight)
    val frame = padding.calculateStartPadding(direction) + padding.calculateEndPadding(direction) + ButtonIcon + ChipGap
    val shoot = frame + labelWidth(stringResource(Res.string.exchange_ask_shoot))
    val stick = frame + labelWidth(stringResource(if (draft.continued != null) Res.string.sticker_stick_back else Res.string.sticker_stick))
    return max(shoot, ChipHeight + ChipGap + stick)
}

/** The dock's main button while asking: the photo first, then Stick with a retake beside it. */
@Composable
internal fun AskButtons(draft: StickerDraft, shoot: () -> Unit, send: () -> Unit) {
    if (draft.ask.shot == null) {
        Button(shoot, ButtonDefaults.shapes(), Modifier.height(ChipHeight)) {
            Symbol("photo_camera", size = ButtonIcon)
            Spacer(Modifier.width(ChipGap))
            Text(stringResource(Res.string.exchange_ask_shoot), maxLines = 1)
        }
    } else {
        Retake(Res.string.exchange_retake, shoot)
        Spacer(Modifier.width(ChipGap))
        StickButton(draft, send)
    }
}

@Composable
private fun Retake(label: StringResource, onClick: () -> Unit) {
    val name = stringResource(label)
    Tooltip(name) {
        FilledTonalIconButton(onClick, IconButtonDefaults.shapes(), Modifier.size(ChipHeight)) {
            Symbol("replay", size = ButtonIcon, contentDescription = name)
        }
    }
}
