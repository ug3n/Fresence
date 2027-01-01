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
import androidx.compose.material3.TimePicker
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import app.fresence.model.pickedDay
import app.fresence.model.scene.TileSettingField
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.ui.editor.city.CityChoice
import app.fresence.ui.editor.city.CitySheet
import app.fresence.ui.factory.PressedSettingRow
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.action_remove
import app.fresence.ui.resources.editor_add_time
import app.fresence.ui.resources.editor_flight_callsign
import app.fresence.ui.resources.editor_flight_destination
import app.fresence.ui.resources.editor_flight_number
import app.fresence.ui.resources.editor_flight_origin
import app.fresence.ui.resources.editor_icon
import app.fresence.ui.resources.editor_label
import app.fresence.ui.resources.editor_value_text
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.ToggleButton
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.time.twoDigits
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.FlightTile
import fresence.content.v1.MeasureTile
import fresence.content.v1.TilePlace
import fresence.content.v1.TimeMode
import fresence.content.v1.WeatherPlace
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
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

internal fun LocalDate.short() = "$day ${month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)} $year"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimePick(time: LocalTime?, removable: Boolean, onPick: (LocalTime?) -> Unit, onClose: () -> Unit) {
    val state = rememberTimePickerState(time?.hour ?: DEFAULT_HOUR, time?.minute ?: 0, is24Hour = true)
    val pick: (LocalTime?) -> Unit = {
        onPick(it)
        onClose()
    }
    FresenceDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = { pick(LocalTime(state.hour, state.minute)) },
                modifier = Modifier.focusRequester(rememberFocusOnShow()),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.action_done)) }
        },
        dismissButton = {
            if (removable && time != null) {
                TextButton(onClick = { pick(null) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.action_remove)) }
            }
            CancelButton(onClose)
        },
        text = { TimePicker(state, Modifier.fillMaxWidth()) },
    )
}

private const val DEFAULT_HOUR = 12
private const val MINUTES_IN_HOUR = 60
private const val MINUTES_IN_DAY = 24 * MINUTES_IN_HOUR
private const val YEAR_DIGITS = 4

/** A date, a time or a place of a tile's settings. */
@Composable
internal fun TileSettingPicker(field: TileSettingField, value: FieldValue?, city: CityChoice?, onPick: (FieldValue) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val close = { picking = false }
    val open = { picking = true }
    when (field.type) {
        "date" -> {
            val date = value?.date?.let {
                LocalDate.Formats.ISO.parseOrNull("${it.year.toString().padStart(YEAR_DIGITS, '0')}-${twoDigits(it.month)}-${twoDigits(it.day)}")
            }
            PressedSettingRow(field, date?.short(), onClick = open)
            if (picking) DatePick(date, { onPick(FieldValue(date = Date(year = it.year, month = it.month.number, day = it.day))) }, close)
        }

        "time" -> {
            val time = value?.time?.takeIf { it in 0 until MINUTES_IN_DAY }?.let { LocalTime(it / MINUTES_IN_HOUR, it % MINUTES_IN_HOUR) }
            PressedSettingRow(field, time?.let { "${twoDigits(it.hour)}:${twoDigits(it.minute)}" }, onClick = open)
            if (picking) {
                TimePick(time, removable = false, { at -> at?.let { onPick(FieldValue(time = it.hour * MINUTES_IN_HOUR + it.minute)) } }, close)
            }
        }

        "place" -> if (city != null) {
            val place = value?.place
            PressedSettingRow(field, place?.name, onClick = open)
            if (picking) {
                val picked = place?.let { WeatherPlace(name = it.name, area = it.area, lat_e4 = it.lat_e4, lon_e4 = it.lon_e4) }
                CitySheet(
                    CityChoice(picked, city.search, city.locator, city.dialog, byIp = false),
                    onPick = { chosen ->
                        chosen?.let { onPick(FieldValue(place = TilePlace(name = it.name, area = it.area, lat_e4 = it.lat_e4, lon_e4 = it.lon_e4))) }
                    },
                    onDismiss = close,
                )
            }
        }
    }
}

internal class PickedMoment(val date: LocalDate, val time: LocalTime?)

internal fun MeasureTile.pickedMoment(zone: TimeZone): PickedMoment? =
    pickedDay?.let { PickedMoment(it, null) } ?: at?.toInstant()?.toLocalDateTime(zone)?.let { PickedMoment(it.date, it.time) }

internal fun MeasureTile.at(moment: PickedMoment, zone: TimeZone): MeasureTile = copy(
    at = moment.time?.let { moment.date.atTime(it).toInstant(zone).toWire() },
    day = if (moment.time == null) moment.date.toString() else null,
    time_mode = TimeMode.TIME_MODE_UNSPECIFIED,
)

@Composable
internal fun DateAndTime(moment: PickedMoment, removable: Boolean = true, onPick: (PickedMoment) -> Unit) {
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        PickButton("calendar_today", moment.date.short(), leading = true, Modifier.weight(1f)) { pickingDate = true }
        val time = moment.time?.let { "${twoDigits(it.hour)}:${twoDigits(it.minute)}" } ?: stringResource(Res.string.editor_add_time)
        PickButton("schedule", time, leading = false, Modifier.weight(1f)) { pickingTime = true }
    }
    if (pickingDate) DatePick(moment.date, { onPick(PickedMoment(it, moment.time)) }) { pickingDate = false }
    if (pickingTime) TimePick(moment.time, removable, { onPick(PickedMoment(moment.date, it)) }) { pickingTime = false }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickButton(icon: String, text: String, leading: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ToggleButton(
        checked = false,
        onCheckedChange = { onClick() },
        modifier = modifier,
        shapes = if (leading) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
        colors = ToggleButtonDefaults.tonalToggleButtonColors(),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) {
        Symbol(icon, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(text, maxLines = 1)
    }
}
