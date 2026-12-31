package app.fresence.ui.editor.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.graphics.shapes.Morph
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.REQUEST_PICTURES_MAX
import app.fresence.model.scene.TileRun
import app.fresence.ui.factory.AskChip
import app.fresence.ui.factory.AskKind
import app.fresence.ui.factory.AskMenu
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskRequest
import app.fresence.ui.factory.AskResult
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.FieldWidth
import app.fresence.ui.factory.PictureFault
import app.fresence.ui.factory.WorkShape
import app.fresence.ui.factory.atWork
import app.fresence.ui.factory.gaveUpReason
import app.fresence.ui.factory.starter
import app.fresence.ui.factory.workingBlocks
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_drawing_card
import app.fresence.ui.resources.ask_fix_card
import app.fresence.ui.resources.ask_fix_tile
import app.fresence.ui.resources.ask_hint
import app.fresence.ui.resources.ask_photo_not_a_picture
import app.fresence.ui.resources.ask_photo_too_large
import app.fresence.ui.resources.ask_photo_too_many
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.factory_agent_failed
import app.fresence.ui.resources.factory_looked_over
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_try_again
import app.fresence.ui.resources.factory_waiting
import app.fresence.ui.resources.picture_unreadable
import app.fresence.ui.resources.tile_wait_drawing
import app.fresence.ui.resources.tile_wait_reading
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.pressable
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

internal const val ASK_FIELD_TAG = "ask-field"

private val FieldFoot = 14.dp
private val RestHeight = 64.dp
private val OpenHeight = 108.dp
private val AddBesideSend = 48.dp
private val AddFoot = 6.dp
private const val CHIP_FROM = 0.4f
private const val QUARTER = 90f

/** The field that asks the agent: `card` is the room id in hex, empty for the main card. */
internal class EditorAsk(val state: AskState, val card: String, val cardsFull: Boolean, val use: (AskResult.Card) -> Unit)

/** Whether the choice of agents is open; the card behind it steps back. */
@Stable
internal class AskChoosing {
    var on by mutableStateOf(false)
}

@Composable
internal fun AskField(ask: EditorAsk, work: EditorWork, choosing: AskChoosing, modifier: Modifier = Modifier) {
    val state = ask.state
    val middle by state.middle.collectAsStateWithLifecycle()
    val drawers by state.agents.drawers.collectAsStateWithLifecycle()
    LaunchedEffect(state) { state.agents.load() }
    DisposableEffect(choosing) { onDispose { choosing.on = false } }
    val request = middle.atWork
    var focused by remember { mutableStateOf(false) }
    val pictured = state.pictures(ask.card).isNotEmpty()
    val written = request == null && (focused || choosing.on || pictured || state.draft(ask.card).isNotEmpty())
    TellComplaint(state)
    val open by animateFloatAsState(if (written) 1f else 0f, Motion.settle, label = "ask-open")
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = FieldFoot).testTag(ASK_FIELD_TAG).onFocusChanged { focused = it.hasFocus },
        Alignment.BottomCenter,
    ) {
        KeyedContent(
            targetState = request,
            modifier = Modifier.fillMaxWidth().drawBehind {
                drawRoundRect(colors.surfaceContainerHighest, cornerRadius = CornerRadius(lerp(32.dp, 28.dp, open).toPx()))
            },
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
            contentAlignment = Alignment.BottomCenter,
            contentKey = { it != null },
            label = "ask-field",
        ) { asked ->
            if (asked != null) {
                AskInWork(ask, asked, drawers.starter()?.id, Modifier.fillMaxWidth())
            } else {
                AskWrite(ask, work, AskWriting(middle, drawers, choosing) { open })
            }
        }
    }
}

@Composable
private fun TellComplaint(state: AskState) {
    val complaint = state.complaint ?: return
    val text = when (complaint.fault) {
        PictureFault.TOO_MANY -> stringResource(Res.string.ask_photo_too_many, REQUEST_PICTURES_MAX)
        PictureFault.TOO_LARGE -> stringResource(Res.string.ask_photo_too_large)
        PictureFault.NOT_A_PICTURE -> stringResource(Res.string.ask_photo_not_a_picture)
        PictureFault.UNREADABLE -> stringResource(Res.string.picture_unreadable)
        PictureFault.NOT_KEPT -> stringResource(KitRes.string.error_failed)
    }
    val runner = LocalRunner.current
    LaunchedEffect(complaint) {
        runner.tell(text, NoticeKind.ERROR)
        state.heard(complaint)
    }
}

/** The draft with the caret of this field. */
@Stable
internal class TypedText(text: String) {
    private var held by mutableStateOf(atEnd(text))

    fun showing(text: String) = if (held.text == text) held else atEnd(text)

    fun take(next: TextFieldValue) {
        held = next
    }

    fun toEnd(text: String) = take(atEnd(text))

    private fun atEnd(text: String) = TextFieldValue(text, TextRange(text.length))
}

private class AskWriting(val middle: AskMiddle, val drawers: Drawers, val choosing: AskChoosing, val open: () -> Float)

@Composable
private fun AskWrite(ask: EditorAsk, work: EditorWork, writing: AskWriting) {
    val state = ask.state
    val drawers = writing.drawers
    val choosing = writing.choosing
    val keepAs = stringResource(Res.string.card_kept_name)
    val subject = rememberAskSubject(ask, work, writing.middle)
    val text = state.draft(ask.card)
    val field = remember { FocusRequester() }
    val send = { state.send(ask.card, work.shown, keepAs, CardMakeup.MIX, drawers.starter()?.id, subject) }
    val open = writing.open()
    val near = open.coerceIn(0f, 1f)
    val pictures = state.pictures(ask.card)
    val textEnd = if (pictures.isEmpty()) 22.dp else askPicturesRoom(pictures.size)
    val addsBesideSend = state.takesPictures && pictures.isEmpty()
    val picker = work.env.platform.mediaPicker.takeIf { state.takesPictures }
    if (picker != null) TakeWindowMedia(state, ask.card, picker)
    val typed = remember { TypedText(text) }
    AnswerCall(state, ask.card, typed, field)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        Row(
            Modifier.fillMaxWidth().heightIn(min = lerp(RestHeight, OpenHeight, open))
                .padding(start = if (subject == null) 22.dp else 10.dp, end = lerp(66.dp, textEnd, near), bottom = lerp(0.dp, OpenHeight - RestHeight, near)),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            if (subject != null) AskSubject(state, subject, work)
            AskText(
                typed.showing(text),
                subject,
                {
                    typed.take(it)
                    if (it.text != text) state.type(ask.card, it.text)
                },
                send,
                Modifier.weight(1f).padding(vertical = 18.dp).focusRequester(field)
                    .pastesPictures(state, ask.card, picker),
            )
        }
        val show = ((near - CHIP_FROM) / (1f - CHIP_FROM)).coerceIn(0f, 1f)
        if (show > 0f && state.takesPictures) FieldPictures(ask, work, addsBesideSend, show)
        if (show > 0f && drawers.starter() != null) {
            AskChip(
                drawers,
                choosing.on,
                { choosing.on = true },
                Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = if (addsBesideSend) 110.dp else 66.dp, bottom = 10.dp)
                    .graphicsLayer { alpha = show },
            )
        }
        AskMenu(choosing.on, drawers, width, state.agents::pick) {
            choosing.on = false
            field.requestFocus()
        }
        val press: () -> Unit = { if (text.isNotBlank()) send() else field.requestFocus() }
        AskSend(near, text.isNotBlank(), press, Modifier.align(Alignment.BottomEnd).padding(10.dp))
    }
}

/** With no picture yet the button to add one is in the foot of the field beside send, a fan of pictures takes its top. */
@Composable
private fun BoxScope.FieldPictures(ask: EditorAsk, work: EditorWork, besideSend: Boolean, show: Float) {
    val place = if (besideSend) {
        Modifier.align(Alignment.BottomEnd).padding(end = AddBesideSend, bottom = AddFoot)
    } else {
        Modifier.align(Alignment.TopEnd)
    }
    val buttonTop = if (besideSend) PicturesTopInset else PicturesButtonTop
    AskReferences(ask, work, place.graphicsLayer { alpha = show }, buttonTop, plain = besideSend)
}

@Composable
internal fun TakeWindowMedia(state: AskState, card: String, picker: MediaPicker) {
    DisposableEffect(state, card, picker) {
        val release = picker.claim { state.takeMedia(card, it, picker) }
        onDispose { release() }
    }
}

internal fun Modifier.pastesPictures(state: AskState, card: String, picker: MediaPicker?) = if (picker == null) {
    this
} else {
    onPreviewKeyEvent { it.asksToPaste && state.pasteMedia(card, picker) }
}

// AltGr arrives as Ctrl with Alt, and AltGr+V types a character on some layouts.
private val KeyEvent.asksToPaste
    get() = type == KeyEventType.KeyDown && key == Key.V && (isCtrlPressed || isMetaPressed) && !isAltPressed

@Composable
internal fun AskReferences(ask: EditorAsk, work: EditorWork, modifier: Modifier = Modifier, buttonTop: Dp = PicturesButtonTop, plain: Boolean = false) {
    val state = ask.state
    val picker = work.env.platform.mediaPicker
    val add: () -> Unit = { picker?.let { state.choosePicture(ask.card, it) } }
    AskPictures(state.pictures(ask.card), add, onRemove = { state.removePicture(ask.card, it) }, modifier, buttonTop, plain)
}

@Composable
internal fun AnswerCall(state: AskState, card: String, typed: TypedText, field: FocusRequester) {
    val call = state.call
    LaunchedEffect(call) {
        if (call == null) return@LaunchedEffect
        typed.toEnd(state.draft(card))
        field.requestFocus()
        state.called(call)
    }
}

/** The plus that opens the field and the arrow that sends are one button, `open` is how far it has turned. */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun AskSend(open: Float, ready: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Circle) }
    val sends = open > 0.5f
    val named = stringResource(if (sends) Res.string.factory_send else Res.string.ask_hint)
    Box(modifier) {
        Tooltip(named) {
            Box(
                Modifier.size(44.dp).drawBehind {
                    drawPath(morph.toPath(open).apply { transform(Matrix().apply { scale(size.width, size.height) }) }, colors.primary)
                }.clip(CircleShape).pressable(enabled = ready || !sends, onClick = onClick).semantics { contentDescription = named },
                Alignment.Center,
            ) {
                Symbol("add", Modifier.graphicsLayer { alpha = 1f - open }.rotate(QUARTER * open), tint = colors.onPrimary)
                Symbol("arrow_upward", Modifier.graphicsLayer { alpha = open }.rotate(QUARTER * (open - 1f)), tint = colors.onPrimary)
            }
        }
    }
}

@Composable
internal fun AskText(value: TextFieldValue, subject: AskResult?, onType: (TextFieldValue) -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val hint = when (subject) {
        null -> Res.string.ask_hint
        is AskResult.Card -> Res.string.ask_fix_card
        is AskResult.Tile, is AskResult.Builtin -> Res.string.ask_fix_tile
    }
    BasicTextField(
        value = value,
        onValueChange = onType,
        modifier = modifier.sendOnEnter(onSend),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        maxLines = 3,
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            if (value.text.isEmpty()) {
                Text(
                    stringResource(hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            field()
        },
    )
}

@Composable
private fun AskRequest.line(): String {
    val drawing = drawing
    val gaveUp = gaveUp
    return when {
        drawing?.looking == true -> stringResource(Res.string.factory_looked_over)

        drawing != null && kind == AskKind.CARD -> {
            val minutes = (LocalNow.current.value - drawing.startedAt).inWholeMinutes.toInt().coerceAtLeast(1)
            stringResource(Res.string.ask_drawing_card, drawing.agent, minutes)
        }

        drawing != null -> stringResource(
            if (drawing.calledAt == null) Res.string.tile_wait_reading else Res.string.tile_wait_drawing,
            drawing.agent,
        )

        gaveUp != null -> gaveUpReason(gaveUp.agent, gaveUp.signedOut, gaveUp.outOfTime)
            ?: stringResource(Res.string.factory_agent_failed, gaveUp.agent)

        else -> stringResource(Res.string.factory_waiting)
    }
}

@Composable
internal fun AskInWork(ask: EditorAsk, request: AskRequest, agent: String?, modifier: Modifier = Modifier, rest: Dp = RestHeight) {
    val colors = MaterialTheme.colorScheme
    val drawing: TileRun.Drawing? = request.drawing
    val working = if (drawing == null) Modifier else Modifier.clip(RoundedCornerShape(rest / 2)).workingBlocks(drawing.startedAt)
    val born: Modifier =
        if (request.kind == AskKind.CARD) {
            Modifier
        } else {
            Modifier.onPlaced { placed -> placed.boundsInRoot().takeUnless { it.isEmpty }?.let { ask.state.waits.slots.figure = it } }
        }
    Row(
        modifier.heightIn(min = rest).then(working).padding(start = 22.dp, end = 12.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Box(born.size(FigureSize), Alignment.Center) {
            if (drawing != null) {
                WorkShape(true, FigureSize)
            } else {
                @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                Box(Modifier.size(20.dp).background(colors.primary, MaterialShapes.Cookie4Sided.toShape()))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(request.wish.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(request.line(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
        if (drawing == null && !request.starting && agent != null) {
            val again = stringResource(Res.string.factory_try_again)
            Tooltip(again) {
                FilledIconButton({ ask.state.goOn(request.id, agent) }, Modifier.size(40.dp)) { Symbol("refresh", contentDescription = again) }
            }
        }
        val stop = stringResource(Res.string.factory_stop)
        Tooltip(stop) {
            FilledTonalIconButton({ ask.state.stop(ask.card, request) }, Modifier.size(40.dp)) {
                Symbol(if (drawing == null) "close" else "stop", contentDescription = stop)
            }
        }
    }
}

internal val AskFieldMaxWidth = FieldWidth + 32.dp

private val FigureSize = 22.dp
