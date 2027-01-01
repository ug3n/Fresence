package app.fresence.ui.journal

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.JournalSpec
import app.fresence.ui.StepButton
import app.fresence.ui.editor.DateAndTime
import app.fresence.ui.editor.PickedMoment
import app.fresence.ui.editor.short
import app.fresence.ui.factory.JournalEntry
import app.fresence.ui.factory.JournalForm
import app.fresence.ui.factory.TileJournalState
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.journal_add
import app.fresence.ui.resources.journal_delete
import app.fresence.ui.resources.journal_deleted
import app.fresence.ui.resources.journal_export
import app.fresence.ui.resources.journal_export_failed
import app.fresence.ui.resources.journal_less
import app.fresence.ui.resources.journal_more
import app.fresence.ui.resources.journal_today
import app.fresence.ui.resources.journal_yesterday
import app.fresence.ui.rooms.Pill
import app.fresence.ui.rooms.said
import app.fresence.uikit.Button
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalColumnWidth
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.twoDigits
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private val OuterCorner = 20.dp
private val InnerCorner = 4.dp
private val RowHeight = 56.dp
private val AddHeight = 64.dp
private val FormGap = 12.dp
internal val EntryGap = 2.dp
internal val JournalPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = AddHeight * 2 + 32.dp)
private val StepSize = 64.dp
private val StepCorner = 22.dp
private val ValueSize = 52.sp
private val RowValueSize = 20.sp
private val UNIT_SIZE = 0.62.em

internal const val JOURNAL_ENTRY_TAG = "journal-entry"
internal const val JOURNAL_TIME_TAG = "journal-time"
internal const val JOURNAL_VALUE_TAG = "journal-value"

@Composable
internal fun TileJournalPage(state: TileJournalState, title: String, clock: Clock, saver: FileSaver?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(state) { state.follow() }
    DisposableEffect(state) { onDispose { state.close() } }
    Scaffold(modifier, topBar = { FresenceTopBar(onBack, actions = { ExportAction(state, saver) }) { Text(title) } }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), Alignment.TopCenter) {
            val today = state.today(clock)
            LazyColumn(
                Modifier.widthIn(max = LocalColumnWidth.current).fillMaxSize(),
                contentPadding = JournalPadding,
                verticalArrangement = Arrangement.spacedBy(EntryGap),
            ) { journalRows(state, today) }
            JournalActions(state, Modifier.align(Alignment.BottomCenter)) { if (state.spec != null) AddEntry(state::add) }
        }
    }
    JournalSheet(state)
}

@Composable
internal fun JournalActions(state: TileJournalState, modifier: Modifier = Modifier, adds: @Composable () -> Unit) = Column(
    modifier.padding(16.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    if (state.form == null) Refusal(state.refusal)
    if (state.exportFailed) ErrorLine(stringResource(Res.string.journal_export_failed))
    if (state.undoable != null) Pill(stringResource(Res.string.journal_deleted), state::undo)
    adds()
}

internal fun TileJournalState.today(clock: Clock): LocalDate = dayOf(clock.now().toLocalDateTime(TimeZone.currentSystemDefault()))

internal fun LazyListScope.journalRows(state: TileJournalState, today: LocalDate) {
    val spec = state.spec ?: return
    val days = state.days ?: return
    days.forEach { day ->
        item(key = day.date.toString()) {
            Text(
                dayName(day.date, today),
                Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        day.entries.forEachIndexed { at, entry ->
            item(key = entry.key) {
                val chosen = state.form?.entry?.id == entry.id
                EntryRow(entry, spec, at == 0, at == day.entries.lastIndex, chosen) { if (chosen) state.dismiss() else state.edit(entry) }
            }
        }
    }
}

internal val JournalEntry.key: String get() = id.hex()

@Composable
private fun EntryRow(entry: JournalEntry, spec: JournalSpec, first: Boolean, last: Boolean, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = if (first) OuterCorner else InnerCorner
    val bottom = if (last) OuterCorner else InnerCorner
    val plate by animateColorAsState(if (chosen) colors.secondaryContainer else colors.surfaceContainerHigh, Motion.swapRecolor)
    Row(
        Modifier
            .testTag(JOURNAL_ENTRY_TAG)
            .semantics { selected = chosen }
            .fillMaxWidth()
            .heightIn(min = RowHeight)
            .clip(RoundedCornerShape(top, top, bottom, bottom))
            .drawBehind { drawRect(plate) }
            .pressable(onClick = onClick)
            .padding(horizontal = 18.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text(
            amount(entry.value, spec),
            Modifier.weight(1f).padding(end = 12.dp),
            fontSize = RowValueSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            clockTime(entry.local.time),
            Modifier.testTag(JOURNAL_TIME_TAG),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun AddEntry(onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.height(AddHeight),
        shape = RoundedCornerShape(StepCorner),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 26.dp),
    ) {
        Symbol("add", size = 26.dp)
        Text(stringResource(Res.string.journal_add), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
    }
}

/** Keeps the last form drawn while the sheet slides away. */
@Composable
private fun JournalSheet(state: TileJournalState) {
    val form = state.form
    var shown by remember { mutableStateOf<JournalForm?>(null) }
    if (form != null) shown = form
    val drawn = shown ?: return
    val spec = state.spec ?: return
    FresenceSheet(
        onDismiss = {
            state.dismiss()
            shown = null
        },
        padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        spacing = FormGap,
        closing = form == null,
    ) { EntryForm(drawn, spec, state) }
}

@Composable
internal fun EntryForm(drawn: JournalForm, spec: JournalSpec, state: TileJournalState, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(FormGap)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            ValueStep("remove", stringResource(Res.string.journal_less), state::less)
            Text(
                amount(drawn.value, spec),
                Modifier.weight(1f).testTag(JOURNAL_VALUE_TAG),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = RowValueSize, maxFontSize = ValueSize),
            )
            ValueStep("add", stringResource(Res.string.journal_more), state::more)
        }
        DateAndTime(PickedMoment(drawn.date, drawn.time), removable = false) { picked ->
            state.moment(picked.date, picked.time ?: drawn.time)
        }
        Refusal(state.refusal)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            if (drawn.entry != null) {
                FilledTonalButton(
                    state::delete,
                    Modifier.weight(1f).height(RowHeight),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text(stringResource(Res.string.journal_delete), style = MaterialTheme.typography.titleMedium) }
            }
            Button(state::done, Modifier.weight(1f).height(RowHeight)) {
                Text(stringResource(Res.string.action_done), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun ValueStep(icon: String, label: String, onStep: () -> Unit) = StepButton(
    icon,
    label,
    enabled = true,
    onStep = onStep,
    modifier = Modifier.size(StepSize),
    shapes = IconButtonDefaults.shapes(RoundedCornerShape(StepCorner)),
    iconSize = 28.dp,
)

@Composable
private fun Refusal(refusal: JournalRefusal?) {
    ErrorLine(stringResource((refusal ?: return).said))
}

@Composable
private fun ErrorLine(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)

@Composable
internal fun ExportAction(state: TileJournalState, saver: FileSaver?) {
    if (saver == null || !state.exportable) return
    val label = stringResource(Res.string.journal_export)
    Tooltip(label) {
        IconButton(onClick = { state.export(saver) }) { Symbol("download", contentDescription = label) }
    }
}

@Composable
private fun dayName(date: LocalDate, today: LocalDate): String = when (date) {
    today -> stringResource(Res.string.journal_today)
    today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.journal_yesterday)
    else -> date.short()
}

private fun amount(value: Double?, spec: JournalSpec) = buildAnnotatedString {
    append(value?.let(::number) ?: "-")
    if (spec.unit.isNotEmpty()) withStyle(SpanStyle(fontSize = UNIT_SIZE, fontWeight = FontWeight.Medium)) { append(" ${spec.unit}") }
}

private fun number(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

private fun clockTime(time: LocalTime) = "${twoDigits(time.hour)}:${twoDigits(time.minute)}"
