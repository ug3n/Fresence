package app.fresence.ui.rooms.ask

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.LocalTileActs
import app.fresence.model.PlaceSearch
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAskType
import app.fresence.ui.layer.GrownColors
import app.fresence.ui.layer.GrownTile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.tile_ask_bounds
import app.fresence.ui.resources.tile_ask_failed
import app.fresence.ui.resources.tile_ask_too_long
import app.fresence.ui.rooms.OwnTileActs
import app.fresence.ui.rooms.link.TileLinkLayer
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.safeDrawingAboveKeyboard
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.time.twoDigits
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

private val PanelPadding = 22.dp
private val PanelHeight = 300.dp
private val DoneSize = 56.dp
private const val QUIET_ALPHA = 0.7f
private const val CHIP_ALPHA = 0.12f
private const val MINUTES = 60

@Composable
internal fun TileLayers() {
    TileLinkLayer()
    val asking = (LocalTileActs.current as? OwnTileActs)?.asking ?: return
    TileAskLayer(asking)
}

/** The one field of an add act, typed inside the tapped tile grown over the dimmed screen. */
@Composable
private fun TileAskLayer(asking: TileAsking) {
    GrownTile(
        subject = asking.question,
        spot = { it.spot },
        title = { it.ask.label },
        onDismiss = asking::cancel,
        insets = WindowInsets.safeDrawingAboveKeyboard,
        minHeight = PanelHeight,
        maxHeight = PanelHeight,
    ) { asked, colors -> Asked(asking, asked, colors) }
}

@Composable
private fun Asked(asking: TileAsking, asked: AskedTile, colors: GrownColors) {
    val send = { asked.entered()?.let { asking.answer(asked, it) } ?: Unit }
    val escape = Modifier.onKeyEvent {
        (it.key == Key.Escape).also { isEscape -> if (isEscape && it.type == KeyEventType.KeyUp) asking.cancel() }
    }
    Column(escape.fillMaxSize().padding(PanelPadding)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (asked.ask.type) {
                TileAskType.TEXT, TileAskType.NUMBER -> Typed(asked, colors, send)
                TileAskType.CHOICE -> Choices(asking, asked, colors)
                TileAskType.DATE -> PickedDate(asked, asking.pickers)
                TileAskType.TIME -> PickedTime(asked, asking.pickers)
                TileAskType.PLACE -> PickedPlace(asked, asking.places, asking.pickers)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val refusal = asked.refusal
            Text(
                refusal?.let { said(it, asked) } ?: asked.ask.label,
                Modifier.weight(1f),
                color = if (refusal == null) colors.content.copy(alpha = QUIET_ALPHA) else colors.content,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
            )
            if (asked.ask.type != TileAskType.CHOICE) Done(asked, colors, send)
        }
    }
}

@Composable
private fun Done(asked: AskedTile, colors: GrownColors, onDone: () -> Unit) {
    val typing = asked.ask.type == TileAskType.TEXT || asked.ask.type == TileAskType.NUMBER
    val done = stringResource(Res.string.action_done)
    Tooltip(done) {
        FilledIconButton(
            onDone,
            Modifier.size(DoneSize).then(if (typing) Modifier else Modifier.focusRequester(rememberFocusOnShow())),
            enabled = asked.entered() != null,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = colors.content,
                contentColor = colors.plate,
                disabledContainerColor = colors.content.copy(alpha = CHIP_ALPHA),
                disabledContentColor = colors.content.copy(alpha = QUIET_ALPHA),
            ),
        ) { Symbol("check", contentDescription = done) }
    }
}

@Composable
private fun said(refusal: TileAnswered, asked: AskedTile): String = when (refusal) {
    TileAnswered.TooLong -> stringResource(Res.string.tile_ask_too_long, asked.ask.maxChars)
    TileAnswered.Invalid -> stringResource(Res.string.tile_ask_bounds, bound(asked.ask.min), bound(asked.ask.max))
    TileAnswered.Added, TileAnswered.Empty, TileAnswered.Unavailable, is TileAnswered.Refused -> stringResource(Res.string.tile_ask_failed)
}

private fun bound(value: Double?) = value?.toString()?.removeSuffix(".0") ?: "…"

@Composable
private fun large() = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold)

@Composable
private fun Typed(asked: AskedTile, colors: GrownColors, onSend: () -> Unit) {
    val number = asked.ask.type == TileAskType.NUMBER
    val style = large().copy(color = colors.content)
    BasicTextField(
        value = asked.typed,
        onValueChange = asked::type,
        modifier = Modifier.fillMaxSize()
            .focusRequester(rememberFocusOnShow())
            .sendOnEnter(onSend)
            .semantics { contentDescription = asked.ask.label },
        textStyle = style,
        cursorBrush = SolidColor(colors.content),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onSend() }),
        singleLine = number,
        decorationBox = { field ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    if (asked.typed.isEmpty()) {
                        Text(asked.ask.hint, color = colors.content.copy(alpha = CHIP_ALPHA * 3), style = style.copy(color = Color.Unspecified))
                    }
                    field()
                }
                if (asked.ask.unit.isNotEmpty()) Text(asked.ask.unit, style = style)
            }
        },
    )
}

@Composable
private fun Choices(asking: TileAsking, asked: AskedTile, colors: GrownColors) {
    val first = rememberFocusOnShow()
    FlowRow(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        asked.ask.choices.forEachIndexed { i, choice ->
            Button(
                { asking.answer(asked, FieldValue(choice = choice.key)) },
                Modifier.heightIn(min = DoneSize).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                colors = ButtonDefaults.buttonColors(colors.content.copy(alpha = CHIP_ALPHA), colors.content),
            ) { Text(choice.title, style = MaterialTheme.typography.titleLarge) }
        }
    }
}

@Composable
private fun Value(text: String, onOpen: () -> Unit) {
    TextButton(onOpen, colors = ButtonDefaults.textButtonColors(contentColor = androidx.compose.material3.LocalContentColor.current)) {
        Text(text, style = large())
    }
}

@Composable
private fun PickedDate(asked: AskedTile, pickers: AskPickers?) {
    if (pickers == null) return
    val today = LocalNow.current.value.toLocalDateTime(TimeZone.currentSystemDefault()).date
    val date = asked.picked?.date?.let { LocalDate(it.year, it.month, it.day) } ?: today
    LaunchedEffect(asked) { if (asked.picked == null) asked.pick(date.wire()) }
    var picking by remember { mutableStateOf(false) }
    Value(pickers.label(date)) { picking = true }
    if (picking) pickers.Date(date, { asked.pick(it.wire()) }) { picking = false }
}

private fun LocalDate.wire() = FieldValue(date = Date(year, month.number, day))

@Composable
private fun PickedTime(asked: AskedTile, pickers: AskPickers?) {
    val now = LocalNow.current.value.toLocalDateTime(TimeZone.currentSystemDefault()).time
    val minute = asked.picked?.time ?: (now.hour * MINUTES + now.minute)
    LaunchedEffect(asked) { if (asked.picked == null) asked.pick(FieldValue(time = minute)) }
    var picking by remember { mutableStateOf(false) }
    Value("${twoDigits(minute / MINUTES)}:${twoDigits(minute % MINUTES)}") { picking = true }
    if (picking) {
        pickers?.Time(LocalTime(minute / MINUTES, minute % MINUTES), { asked.pick(FieldValue(time = it.hour * MINUTES + it.minute)) }) { picking = false }
    }
}

@Composable
private fun PickedPlace(asked: AskedTile, search: PlaceSearch?, pickers: AskPickers?) {
    val place = asked.picked?.place
    var picking by remember { mutableStateOf(false) }
    Value(place?.name ?: asked.ask.hint.ifEmpty { asked.ask.label }) { picking = true }
    if (picking && search != null) {
        pickers?.Place(place, search, { asked.pick(FieldValue(place = it)) }) { picking = false }
    }
}
