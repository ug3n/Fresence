package app.fresence.ui.room.sticker

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.rememberQuestionLobe
import app.fresence.card.sticker.rememberWordsLayout
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.exchange_ask_dinner
import app.fresence.ui.resources.exchange_ask_feet
import app.fresence.ui.resources.exchange_ask_needs_camera
import app.fresence.ui.resources.exchange_ask_opens
import app.fresence.ui.resources.exchange_ask_own
import app.fresence.ui.resources.exchange_ask_ready
import app.fresence.ui.resources.exchange_ask_shoot
import app.fresence.ui.resources.exchange_ask_table
import app.fresence.ui.resources.exchange_ask_title
import app.fresence.ui.resources.exchange_ask_where
import app.fresence.ui.resources.exchange_ask_window
import app.fresence.ui.resources.exchange_retake
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.blockTouches
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.theme.cardSurface
import org.jetbrains.compose.resources.stringResource

const val ASK_FIELD_TAG = "exchange-ask-field"
const val ASK_PAPER_TAG = "exchange-ask-paper"

private const val QUIET = 0.7f
private const val CHIPS_IN_ROW = 2
private val AskPaper = 304.dp
private val AskMargin = 12.dp
private val ChipHeight = 48.dp
private val ChipGap = 8.dp
private val FieldShape = RoundedCornerShape(16.dp)
private val ReadyQuestions = listOf(
    Res.string.exchange_ask_window,
    Res.string.exchange_ask_dinner,
    Res.string.exchange_ask_where,
    Res.string.exchange_ask_table,
    Res.string.exchange_ask_feet,
)

@Composable
internal fun ColumnScope.ExchangeAskPanel(draft: StickerDraft, live: Boolean, refused: Boolean, placed: (LayoutCoordinates) -> Unit, onShoot: () -> Unit) {
    val layout = rememberWordsLayout()
    val lobe = rememberQuestionLobe()
    SideEffect {
        draft.words.layout = layout
        draft.ask.lobe = lobe
    }
    val ready = ReadyQuestions.map { stringResource(it) }
    val typedBefore = draft.ask.question.isNotBlank() && draft.ask.question !in ready
    var typing by remember(draft) { mutableStateOf(typedBefore) }
    Column(
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = AskMargin),
        Arrangement.spacedBy(AskMargin, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        AskTitle(draft.name, refused)
        Box(
            Modifier.weight(1f, fill = false).sizeIn(maxWidth = AskPaper, maxHeight = AskPaper).aspectRatio(1f)
                .onGloballyPositioned(placed).blockTouches().testTag(ASK_PAPER_TAG),
        ) {
            if (!draft.flying) StickerPaper(draft.art(), Modifier.matchParentSize())
        }
    }
    Column(
        Modifier.widthIn(max = EditorMaxWidth).fillMaxWidth().blockTouches().padding(horizontal = AskMargin),
        Arrangement.spacedBy(ChipGap),
    ) {
        Crossfade(typing, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) { own ->
            if (own) {
                OwnQuestion(draft.ask, ready, live) { typing = false }
            } else {
                QuestionChips(ready, draft.ask.question, live, onPick = { draft.ask.write(it) }, onOwn = { typing = true })
            }
        }
        ShootButton(again = draft.ask.shot != null, live, onShoot)
    }
}

@Composable
private fun AskTitle(name: String, refused: Boolean) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
        stringResource(Res.string.exchange_ask_title, name),
        color = OnVeil,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.titleMedium,
    )
    Crossfade(refused, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) { needsCamera ->
        Text(
            stringResource(if (needsCamera) Res.string.exchange_ask_needs_camera else Res.string.exchange_ask_opens),
            Modifier.fillMaxWidth(),
            color = if (needsCamera) OnVeil else OnVeil.copy(alpha = QUIET),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun QuestionChips(ready: List<String>, question: String, live: Boolean, onPick: (String) -> Unit, onOwn: () -> Unit) {
    val own = stringResource(Res.string.exchange_ask_own)
    Column(verticalArrangement = Arrangement.spacedBy(ChipGap)) {
        (ready + own).chunked(CHIPS_IN_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(ChipGap)) {
                row.forEach { text ->
                    val picked = if (text == own) question.isNotBlank() && question !in ready else text == question
                    QuestionChip(text, picked, live, { if (text == own) onOwn() else onPick(text) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuestionChip(text: String, picked: Boolean, live: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val container = if (picked) colors.primary else colors.cardSurface
    val content = if (picked) colors.onPrimary else colors.onSurface
    Button(
        onClick = { if (live) onClick() },
        modifier = modifier.height(ChipHeight).semantics { selected = picked },
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(container, content),
        contentPadding = PaddingValues(horizontal = ChipGap),
    ) { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun OwnQuestion(ask: ExchangeAsk, ready: List<String>, live: Boolean, onReady: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    var value by remember {
        val text = ask.question.takeUnless { it in ready }.orEmpty()
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    LaunchedEffect(focus) { focus.requestFocus() }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.text == value.text || ask.write(it.text)) value = it },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(ASK_FIELD_TAG),
        enabled = live,
        placeholder = { Text(stringResource(Res.string.exchange_ask_own)) },
        trailingIcon = {
            val back = stringResource(Res.string.exchange_ask_ready)
            Tooltip(back) {
                IconButton(onClick = onReady) { Symbol("close", contentDescription = back, tint = colors.onSurface) }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = leaveOnDone(),
        shape = FieldShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.cardSurface,
            unfocusedContainerColor = colors.cardSurface,
            disabledContainerColor = colors.cardSurface,
        ),
    )
}

@Composable
private fun ShootButton(again: Boolean, live: Boolean, onShoot: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().height(ChipHeight)
    val shoot = { if (live) onShoot() }
    if (again) {
        FilledTonalButton(shoot, ButtonDefaults.shapes(), modifier) { Text(stringResource(Res.string.exchange_retake)) }
    } else {
        Button(shoot, ButtonDefaults.shapes(), modifier) { Text(stringResource(Res.string.exchange_ask_shoot)) }
    }
}
