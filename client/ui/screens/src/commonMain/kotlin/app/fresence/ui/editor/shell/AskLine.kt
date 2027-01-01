package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.CardMakeup
import app.fresence.ui.editor.PushedOutUndo
import app.fresence.ui.editor.QuickPackHold
import app.fresence.ui.editor.SheetStrip
import app.fresence.ui.editor.UndoSize
import app.fresence.ui.editor.UseMainButton
import app.fresence.ui.editor.inertDim
import app.fresence.ui.editor.picking
import app.fresence.ui.factory.AgentIcon
import app.fresence.ui.factory.AskMenu
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskRequest
import app.fresence.ui.factory.AskResult
import app.fresence.ui.factory.AskSend
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.FieldWidth
import app.fresence.ui.factory.SeenOnceInItsCell
import app.fresence.ui.factory.askSubject
import app.fresence.ui.factory.atWork
import app.fresence.ui.factory.modelsOfChosen
import app.fresence.ui.factory.ownTile
import app.fresence.ui.factory.remakable
import app.fresence.ui.factory.shownName
import app.fresence.ui.factory.starter
import app.fresence.ui.layer.inertUnless
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.factory_remake_request
import app.fresence.ui.resources.packs_open
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.onTap
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

private val LineHeight = 56.dp
private val LineCorner = RoundedCornerShape(28.dp)
private val LineButton = 44.dp
private val LineInset = 6.dp
private val LineGap = 8.dp
private val LinePictureInset = 8.dp
private val TextInset = 16.dp
private val AboveLineGap = 8.dp

@Composable
internal fun askStrip(work: EditorWork, ask: EditorAsk, sheet: SheetAsk): SheetStrip {
    val density = LocalDensity.current
    val height = remember { mutableStateOf(LineHeight) }
    val below = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    SeenOnceInItsCell(ask.state.waits)
    return SheetStrip(height, below, compact = false, progress = { 0f }, ownsUndo = false) {
        Column(Modifier.fillMaxWidth().onSizeChanged { height.value = with(density) { it.height.toDp() } }) {
            AboveLine(work)
            AskLine(ask, work, sheet.choosing)
        }
    }
}

@Composable
private fun AboveLine(work: EditorWork) {
    val frame = work.frame
    val pushedOut = frame.undo.pill
    val main = offersMainCard(frame)
    AnimatedVisibility(
        main || pushedOut != null,
        enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(Motion.swapIn),
        exit = fadeOut(Motion.swapOut) + shrinkVertically(Motion.shrinkAfterSwapOut),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = AboveLineGap), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(main, enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
                UseMainButton(frame.onUseMain)
            }
            PushedOutUndo(pushedOut, frame.undo.take, Modifier.weight(1f).height(UndoSize))
        }
    }
}

@Composable
internal fun rememberAskSubject(ask: EditorAsk, work: EditorWork, middle: AskMiddle): AskResult? {
    val tiles by ask.state.tiles.view.collectAsStateWithLifecycle()
    val widget = work.index?.let { work.widgets[it] }
    LaunchedEffect(widget?.id) { ask.state.chose(widget?.id) }
    val about = widget?.takeUnless { ask.state.isDetached(it.id) }
    val chosen = about?.ownTile?.let { id -> tiles.tiles.firstOrNull { it.id == id } }
    val builtin = about?.takeIf { it.remakable }?.let { AskResult.Builtin(it.id, stringResource(Res.string.factory_remake_request, it.shownName())) }
    return askSubject(middle, chosen, builtin)
}

@Composable
private fun AskLine(ask: EditorAsk, work: EditorWork, choosing: AskChoosing) {
    val state = ask.state
    val middle by ask.middle.collectAsStateWithLifecycle()
    val drawers by state.agents.drawers.collectAsStateWithLifecycle()
    LaunchedEffect(state) { state.agents.load() }
    DisposableEffect(choosing) { onDispose { choosing.on = false } }
    KeyedContent(
        targetState = middle.atWork,
        contentKey = { it != null },
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
        label = "ask-line",
        modifier = Modifier.fillMaxWidth().testTag(ASK_FIELD_TAG).onTap(Unit) {}
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, LineCorner),
        contentAlignment = Alignment.BottomCenter,
    ) { asked ->
        if (asked != null) {
            LineInWork(ask, work, asked, drawers.starter()?.id)
        } else {
            LineWrite(ask, work, middle, drawers, choosing)
        }
    }
}

@Composable
private fun LineInWork(ask: EditorAsk, work: EditorWork, asked: AskRequest, agent: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (ask.fieldless && !standsIn(ask)) {
            Box(Modifier.padding(start = LineInset).size(LineButton), Alignment.Center) { SetsPick(work) }
        }
        AskInWork(ask, asked, agent, Modifier.weight(1f), LineHeight)
    }
}

@Composable
private fun LineWrite(ask: EditorAsk, work: EditorWork, middle: AskMiddle, drawers: Drawers, choosing: AskChoosing) {
    val state = ask.state
    val keepAs = stringResource(Res.string.card_kept_name)
    val subject = rememberAskSubject(ask, work, middle)
    val text = state.draft(ask.card)
    var focused by remember { mutableStateOf(false) }
    var inSets by remember { mutableStateOf(false) }
    val pictures = state.pictures(ask.card)
    val planned = middle is AskMiddle.Planned
    val showsPictures = state.offersPictures(ask.card, middle)
    val picker = work.env.platform.mediaPicker.takeIf { state.takesPictures }
    if (picker != null) TakeWindowMedia(state, ask.card, picker)
    val written = focused && !inSets || choosing.on || text.isNotEmpty() || pictures.isNotEmpty()
    val open = animateFloatAsState(if (written) 1f else 0f, Motion.settle, label = "ask-open")
    val field = remember { FocusRequester() }
    val typed = remember { TypedText(text) }
    AnswerCall(state, ask.card, typed, field)
    val send = { state.send(ask.card, work.shown, keepAs, CardMakeup.MIX, drawers.starter()?.id, subject, ask.middle.value) }
    BoxWithConstraints(Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }) {
        val menuWidth = minOf(maxWidth, FieldWidth)
        Row(Modifier.fillMaxWidth().heightIn(min = LineHeight).padding(horizontal = LineInset), Arrangement.spacedBy(LineGap), Alignment.Bottom) {
            LineLead(work, drawers, written && drawers.starter() != null, choosing) { inSets = it }
            if (subject != null) Box(Modifier.height(LineHeight), Alignment.Center) { AskSubject(state, subject, work) }
            AskText(
                typed.showing(text),
                subject,
                {
                    typed.take(it)
                    if (it.text != text) state.type(ask.card, it.text)
                },
                send,
                Modifier.weight(1f).padding(vertical = TextInset).focusRequester(field).pastesPictures(state, ask.card, picker),
                planned,
            )
            if (showsPictures) Spacer(Modifier.grownBy(open::value, foldedPictures(pictures.size)))
            val press: () -> Unit = { if (text.isNotBlank()) send() else field.requestFocus() }
            LineSend(open::value, text.isNotBlank(), press)
        }
        if (showsPictures && written) LinePictures(ask, work, open::value)
        AskMenu(choosing.on, drawers, menuWidth, state.agents::pick) {
            choosing.on = false
            field.requestFocus()
        }
    }
}

@Composable
private fun BoxScope.LinePictures(ask: EditorAsk, work: EditorWork, open: () -> Float) {
    AskReferences(
        ask,
        work,
        Modifier.matchParentSize().padding(end = LineInset + LineButton + LineGap - PicturesEndInset)
            .wrapContentSize(Alignment.BottomEnd, unbounded = true)
            .offset(y = PicturesCrossOut - LinePictureInset)
            .graphicsLayer { alpha = open().coerceIn(0f, 1f) },
        buttonTop = PicturesTopInset,
    )
}

private fun Modifier.grownBy(open: () -> Float, width: Dp) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed((width * open().coerceIn(0f, 1f)).roundToPx(), 0))
    layout(placeable.width, 0) { placeable.place(0, 0) }
}

@Composable
private fun LineSend(open: () -> Float, ready: Boolean, onClick: () -> Unit) {
    AskSend(open().coerceIn(0f, 1f), ready, onClick, Modifier.padding(vertical = LineInset))
}

@Composable
private fun LineLead(work: EditorWork, drawers: Drawers, writing: Boolean, choosing: AskChoosing, onSetsFocus: (Boolean) -> Unit) {
    AnimatedContent(
        targetState = writing,
        modifier = Modifier.padding(vertical = LineInset).size(LineButton),
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
        contentAlignment = Alignment.Center,
        label = "ask-lead",
    ) { agent ->
        if (agent) AgentPick(drawers, choosing) else SetsPick(work, Modifier.onFocusChanged { onSetsFocus(it.hasFocus) })
    }
}

@Composable
private fun AgentPick(drawers: Drawers, choosing: AskChoosing) {
    val agent = drawers.chosen ?: return
    val offered = drawers.modelsOfChosen()
    val model = offered.models.firstOrNull { it.id == offered.model }?.name
    val named = listOfNotNull(agent.name, model, offered.effort).joinToString()
    Tooltip(named) {
        Box(
            Modifier.size(LineButton).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer)
                .selectable(choosing.on, role = Role.DropdownList) { choosing.on = true }.semantics { contentDescription = named },
            Alignment.Center,
        ) { AgentIcon(agent, 20.dp, MaterialTheme.colorScheme.onSecondaryContainer) }
    }
}

@Composable
private fun SetsPick(work: EditorWork, modifier: Modifier = Modifier) {
    val open = work.frame.onPacks ?: return
    val usable = rememberUpdatedState(!standsIn(work.frame.ask))
    val dim = inertDim(usable.value)
    val selection by rememberUpdatedState(work.selection)
    val named = stringResource(Res.string.packs_open)
    val fill = MaterialTheme.colorScheme.secondaryContainer
    QuickPackHold(
        work.frame.quick?.invoke()?.picking { selection.select(null) },
        { fill },
        modifier.inertUnless(usable).graphicsLayer { alpha = dim.value },
        growsUp = true,
    ) { rest ->
        Tooltip(named) {
            Box(
                Modifier.size(LineButton).then(rest.surface).clip(CircleShape).drawBehind { drawRect(rest.ownFill()) }
                    .pressable(onClick = open).semantics { contentDescription = named },
                Alignment.Center,
            ) { Symbol("dashboard_customize", size = 20.dp, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        }
    }
}
