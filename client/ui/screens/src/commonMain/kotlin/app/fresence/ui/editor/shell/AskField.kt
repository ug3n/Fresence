package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileRun
import app.fresence.ui.factory.AskKind
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskRequest
import app.fresence.ui.factory.AskResult
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.FactoryEvents
import app.fresence.ui.factory.FactoryVisit
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.Picker
import app.fresence.ui.factory.atWork
import app.fresence.ui.factory.starter
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_drawing_card
import app.fresence.ui.resources.ask_drawing_tile
import app.fresence.ui.resources.ask_fix_card
import app.fresence.ui.resources.ask_fix_tile
import app.fresence.ui.resources.ask_hint
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.factory_agent_failed
import app.fresence.ui.resources.factory_looked_over
import app.fresence.ui.resources.factory_out_of_time
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.factory_signed_out
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_try_again
import app.fresence.ui.resources.factory_waiting
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal const val ASK_FIELD_TAG = "ask-field"

private val FieldWidth = 382.dp
private val FieldFoot = 14.dp

/** The field that asks the agent: `card` is the room id in hex, empty for the main card. */
internal class EditorAsk(val state: AskState, val card: String, val cardsFull: Boolean, val use: (AskResult.Card) -> Unit)

@Composable
internal fun AskField(ask: EditorAsk, work: EditorWork, modifier: Modifier = Modifier) {
    val state = ask.state
    val middle by state.middle.collectAsStateWithLifecycle()
    val drawers by state.agents.drawers.collectAsStateWithLifecycle()
    LaunchedEffect(state) { state.agents.load() }
    val colors = MaterialTheme.colorScheme
    val request = middle.atWork
    Box(
        modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = FieldFoot).heightIn(min = 64.dp).testTag(ASK_FIELD_TAG),
        Alignment.BottomCenter,
    ) {
        val plate = Modifier.fillMaxWidth().animateContentSize(Motion.panel(IntSize(1, 1)))
        val subject = (middle as? AskMiddle.Finished)?.result
        AnimatedContent(
            targetState = request,
            modifier = plate,
            transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
            contentAlignment = Alignment.BottomCenter,
            contentKey = { it != null },
            label = "ask-field",
        ) { asked ->
            if (asked != null) {
                AskInWork(asked, drawers.starter()?.id, state, Modifier.fillMaxWidth())
            } else {
                AskWrite(ask, work, drawers, subject)
            }
        }
    }
}

@Composable
private fun AskWrite(ask: EditorAsk, work: EditorWork, drawers: Drawers, subject: AskResult?) {
    val state = ask.state
    val colors = MaterialTheme.colorScheme
    val keepAs = stringResource(Res.string.card_kept_name)
    var makeup by remember { mutableStateOf(CardMakeup.MIX) }
    var focused by remember { mutableStateOf(false) }
    val text = state.draft(ask.card)
    val open = focused || text.isNotEmpty()
    val byHand: () -> Unit = { work.env.tiles?.let { it.onFactory(FactoryVisit(null, MadeTileSize)) } }
    val send = send@{
        if (text.isBlank()) return@send
        val agent = drawers.starter()
        if (agent == null) byHand() else state.send(ask.card, work.shown, keepAs, makeup, agent.id, subject)
    }
    val named = stringResource(Res.string.factory_send)
    val arrow: @Composable () -> Unit = {
        Tooltip(named) {
            FilledIconButton(send, Modifier.size(40.dp), enabled = text.isNotBlank()) { Symbol("arrow_upward", contentDescription = named) }
        }
    }
    val shape = if (open) RoundedCornerShape(28.dp) else CircleShape
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, shape).padding(horizontal = 10.dp, vertical = if (open) 10.dp else 0.dp)) {
        Row(Modifier.heightIn(min = if (open) 48.dp else 64.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            AskLead(state, subject, open)
            AskText(
                text,
                subject,
                { state.type(ask.card, it) },
                send,
                Modifier.weight(1f).padding(horizontal = if (open) 12.dp else 0.dp).onFocusChanged { focused = it.isFocused },
            )
            if (subject != null && !open) arrow()
        }
        if (open) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    val events = FactoryEvents(onMakeup = { makeup = it }, onModels = {}, onPick = state.agents::pick, onDrawByHand = { byHand() })
                    if (drawers.found.isNotEmpty()) Picker(drawers, makeup, events)
                }
                arrow()
            }
        }
    }
}

@Composable
private fun AskLead(state: AskState, subject: AskResult?, open: Boolean) {
    if (subject != null) {
        AskSubject(state, subject)
    } else if (!open) {
        AskMark()
    }
}

@Composable
private fun AskMark() {
    val colors = MaterialTheme.colorScheme
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    Box(Modifier.size(44.dp).background(colors.primary, MaterialShapes.Cookie9Sided.toShape()), Alignment.Center) {
        Symbol("add", tint = colors.onPrimary)
    }
}

@Composable
private fun AskText(text: String, subject: AskResult?, onType: (String) -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val hint = when (subject) {
        null -> Res.string.ask_hint
        is AskResult.Card -> Res.string.ask_fix_card
        is AskResult.Tile -> Res.string.ask_fix_tile
    }
    BasicTextField(
        value = text,
        onValueChange = onType,
        modifier = modifier.sendOnEnter(onSend),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        maxLines = 3,
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            if (text.isEmpty()) {
                Text(
                    stringResource(hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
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

        drawing != null -> {
            val minutes = (LocalNow.current.value - drawing.startedAt).inWholeMinutes.toInt().coerceAtLeast(1)
            stringResource(if (kind == AskKind.CARD) Res.string.ask_drawing_card else Res.string.ask_drawing_tile, drawing.agent, minutes)
        }

        gaveUp?.signedOut == true -> stringResource(Res.string.factory_signed_out, gaveUp.agent)

        gaveUp?.outOfTime == true -> stringResource(Res.string.factory_out_of_time)

        gaveUp != null -> stringResource(Res.string.factory_agent_failed, gaveUp.agent)

        else -> stringResource(Res.string.factory_waiting)
    }
}

@Composable
private fun AskInWork(request: AskRequest, agent: String?, state: AskState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val drawing: TileRun.Drawing? = request.drawing
    Row(
        modifier.background(colors.surfaceContainerHighest, CircleShape).heightIn(min = 64.dp).padding(start = 22.dp, end = 12.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        @OptIn(ExperimentalMaterial3ExpressiveApi::class)
        Box(Modifier.size(20.dp).background(colors.primary, MaterialShapes.Cookie4Sided.toShape()))
        Column(Modifier.weight(1f)) {
            Text(request.wish.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(request.line(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
        if (drawing == null && agent != null) {
            val again = stringResource(Res.string.factory_try_again)
            Tooltip(again) {
                FilledIconButton({ state.goOn(request, agent) }, Modifier.size(40.dp)) { Symbol("refresh", contentDescription = again) }
            }
        }
        val stop = stringResource(Res.string.factory_stop)
        Tooltip(stop) {
            FilledTonalIconButton({ state.stop(request) }, Modifier.size(40.dp)) {
                Symbol(if (drawing == null) "close" else "stop", contentDescription = stop)
            }
        }
    }
}

internal val AskFieldMaxWidth = FieldWidth + 32.dp
