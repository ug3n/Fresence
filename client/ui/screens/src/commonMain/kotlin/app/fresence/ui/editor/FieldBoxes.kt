@file:Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:lambda-param-event-trailing", "ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.editor_flight_callsign
import app.fresence.ui.resources.editor_flight_destination
import app.fresence.ui.resources.editor_flight_number
import app.fresence.ui.resources.editor_flight_origin
import app.fresence.ui.resources.editor_icon
import app.fresence.ui.resources.editor_label
import app.fresence.ui.resources.editor_pick_date
import app.fresence.ui.resources.editor_value_text
import app.fresence.uikit.CancelButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.rememberFocusOnShow
import fresence.content.v1.FlightTile
import fresence.content.v1.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Instant

internal val InputCorner = RoundedCornerShape(12.dp)
internal val InputHeight = 44.dp

@Composable
internal fun TextAndLabel(text: String, label: String, icon: String?, onText: (String) -> Unit, onLabel: (String) -> Unit, onIcon: ((String?) -> Unit)?) {
    FieldBox(icon, onIcon) {
        InlineField(label, stringResource(Res.string.editor_label), boxLabel(), onLabel)
        InlineField(text, stringResource(Res.string.editor_value_text), boxValue(), onText)
    }
}

@Composable
internal fun LabelBox(label: String, icon: String?, onLabel: (String) -> Unit, onIcon: ((String?) -> Unit)?) {
    FieldBox(icon, onIcon) {
        InlineField(label, stringResource(Res.string.editor_label), boxValue(), onLabel)
    }
}

@Composable
internal fun boxLabel() = MaterialTheme.typography.labelMedium.copy(color = LocalContentColor.current.copy(alpha = 0.75f))

@Composable
internal fun boxValue() = MaterialTheme.typography.titleSmall.copy(color = LocalContentColor.current)

@Composable
internal fun FieldBox(icon: String?, onIcon: ((String?) -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    var sheet by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val field: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            shape = InputCorner,
            color = Color.Transparent,
            modifier = modifier.heightIn(min = InputHeight).border(1.dp, scheme.outlineVariant, InputCorner),
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp), content = content)
            }
        }
    }
    if (onIcon == null) {
        field(Modifier.fillMaxWidth())
        return
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        field(Modifier.weight(1f))
        Box(
            Modifier.fillMaxHeight().width(InputHeight).clip(InputCorner).border(1.dp, scheme.outlineVariant, InputCorner).clickable {
                sheet = true
            },
            contentAlignment = Alignment.Center,
        ) {
            Symbol(icon ?: NO_ICON_SYMBOL, size = 22.dp, contentDescription = stringResource(Res.string.editor_icon))
        }
        if (sheet) {
            IconSheet(icon, onSelect = { chosen ->
                onIcon(chosen)
                sheet = false
            }, onDismiss = { sheet = false })
        }
    }
}

// BasicTextField takes this height for one line only after its first frame, which moves everything below it
@Composable
private fun oneLineHeight(value: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    return with(LocalDensity.current) { ceil(measurer.measure(value, style, maxLines = 1, softWrap = false).getLineBottom(0)).toDp() }
}

@Composable
internal fun InlineField(value: String, hint: String, style: TextStyle, onChange: (String) -> Unit, singleLine: Boolean = true, lines: Int = 4) {
    val faint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    BasicTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().height(if (singleLine) oneLineHeight(value, style) else Dp.Unspecified),
        textStyle = style,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
        keyboardActions = leaveOnDone(),
        maxLines = if (singleLine) 1 else lines,
        cursorBrush = SolidColor(
            MaterialTheme.colorScheme.primary,
        ),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(hint, style = style.copy(color = faint))
                inner()
            }
        },
    )
}

@Composable
internal fun FlightBoxes(flight: FlightTile, lookup: FlightLookup, onChange: (FlightTile) -> Unit) {
    val entry = flight.toEntry()
    val onEntry: (FlightEntry) -> Unit = { onChange(flight.withEntry(it)) }
    val problems = entry.problems(lookup)
    val callsign = entry.callsignDerived(lookup) || entry.airlineUnknown(lookup)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextBox(stringResource(Res.string.editor_flight_number), entry.number, "SU1234", FlightProblem.Number in problems, Modifier.weight(1f)) {
                onEntry(entry.withNumber(it, lookup))
            }
            if (callsign) {
                TextBox(stringResource(Res.string.editor_flight_callsign), entry.callsign, "AFL1234", false, Modifier.weight(1f)) {
                    onEntry(entry.withCallsign(it))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextBox(stringResource(Res.string.editor_flight_origin), entry.origin, "SVO", FlightProblem.Origin in problems, Modifier.weight(1f)) {
                onEntry(entry.withOrigin(it))
            }
            TextBox(
                stringResource(Res.string.editor_flight_destination),
                entry.destination,
                "LED",
                FlightProblem.Destination in problems,
                Modifier.weight(1f),
            ) {
                onEntry(entry.withDestination(it))
            }
        }
    }
}

@Composable
internal fun TextBox(label: String, value: String, hint: String, error: Boolean, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val text: @Composable ColumnScope.() -> Unit = {
        Text(label, style = boxLabel(), color = if (error) MaterialTheme.colorScheme.error else Color.Unspecified, maxLines = 1)
        InlineField(value, hint, boxValue(), onChange)
    }
    Box(modifier) { FieldBox(null, null, text) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatePick(date: LocalDate?, onPick: (LocalDate) -> Unit, onClose: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = date?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds())
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date) }
                    onClose()
                },
                enabled = state.selectedDateMillis != null,
                modifier = Modifier.focusRequester(rememberFocusOnShow()),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.action_done)) }
        },
        dismissButton = { CancelButton(onClose) },
    ) { DatePicker(state) }
}

private val Directions = listOf(TimeMode.TIME_MODE_UNTIL, TimeMode.TIME_MODE_SINCE)

internal fun LocalDate.short() = "$day ${month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)} $year"

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DateWithDirection(date: LocalDate?, direction: TimeMode, onDate: (LocalDate) -> Unit, onDirection: (TimeMode) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        Directions.forEachIndexed { i, option ->
            ToggleButton(
                checked = option == direction,
                onCheckedChange = { onDirection(option) },
                modifier = Modifier.weight(0.8f),
                shapes = if (i == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedMiddleButtonShapes(),
                colors = ToggleButtonDefaults.tonalToggleButtonColors(),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text(stringResource(option.label), maxLines = 1) }
        }
        ToggleButton(
            checked = false,
            onCheckedChange = { picking = true },
            modifier = Modifier.weight(1.4f),
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
            colors = ToggleButtonDefaults.tonalToggleButtonColors(),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Symbol("calendar_today", size = 18.dp)
            Spacer(Modifier.width(6.dp))
            Text(date?.short() ?: stringResource(Res.string.editor_pick_date), maxLines = 1)
        }
    }
    if (picking) DatePick(date, onDate) { picking = false }
}
