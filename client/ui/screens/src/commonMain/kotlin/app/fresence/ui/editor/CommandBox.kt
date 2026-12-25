@file:Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_unit_h
import app.fresence.ui.resources.editor_unit_min
import app.fresence.ui.resources.editor_unit_s
import app.fresence.ui.resources.editor_update_every
import app.fresence.ui.resources.editor_value_examples
import app.fresence.ui.resources.editor_value_kind_command
import app.fresence.ui.resources.editor_value_name
import app.fresence.uikit.FilterChip
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.theme.MonoFamily
import fresence.local.v1.Command
import org.jetbrains.compose.resources.stringResource

private val IntervalUnits = listOf(1, 60, 3600)

internal fun intervalUnit(seconds: Int): Int {
    val shown = seconds.coerceAtLeast(1)
    return IntervalUnits.last { shown % it == 0 && shown >= it }
}

internal fun intervalUnitName(unit: Int) = when (unit) {
    1 -> Res.string.editor_unit_s
    60 -> Res.string.editor_unit_min
    else -> Res.string.editor_unit_h
}

internal fun intervalAmount(seconds: Int) = seconds / intervalUnit(seconds)

internal fun intervalAfterTyping(seconds: Int, typed: String): Int? = typed.toIntOrNull()?.takeIf { it > 0 }?.let { it * intervalUnit(seconds) }

internal fun intervalAfterUnit(seconds: Int, unit: Int): Int = intervalAmount(seconds).coerceAtLeast(1) * unit

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CommandBox(
    command: Command,
    name: String,
    icon: String?,
    examples: List<ValueExample>,
    onCommand: (Command) -> Unit,
    onName: (String) -> Unit,
    onIcon: ((String?) -> Unit)?,
    onExample: (String, Command) -> Unit,
) {
    var ready by remember { mutableStateOf(false) }
    val mono = boxValue().copy(fontFamily = MonoFamily)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldBox(icon, onIcon) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { InlineField(name, stringResource(Res.string.editor_value_name), boxLabel(), onName) }
                Box {
                    Text(
                        stringResource(Res.string.editor_value_examples),
                        Modifier.clip(RoundedCornerShape(50)).clickable { ready = true }.padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (ready) {
                        Popup(alignment = Alignment.TopEnd, onDismissRequest = { ready = false }, properties = PopupProperties(focusable = true)) {
                            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
                                FlowRow(Modifier.width(312.dp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    examples.forEach { example ->
                                        val title = stringResource(example.name)
                                        FilterChip(selected = example.command.command == command.command, onClick = {
                                            onExample(title, example.command)
                                            ready = false
                                        }, label = { Text(title) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Surface(shape = InputCorner, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.heightIn(min = 88.dp).padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$", style = mono.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
                InlineField(command.command, stringResource(Res.string.editor_value_kind_command), mono, {
                    onCommand(command.copy(command = it))
                }, singleLine = false, lines = 8)
            }
        }
        IntervalField(command.interval_s) { onCommand(command.copy(interval_s = it)) }
    }
}

@Composable
private fun IntervalField(seconds: Int, onChange: (Int) -> Unit) {
    var text by remember(seconds) { mutableStateOf(intervalAmount(seconds).toString()) }
    Row(
        Modifier.fillMaxWidth().heightIn(
            min = InputHeight,
        ).border(1.dp, MaterialTheme.colorScheme.outlineVariant, InputCorner).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(Res.string.editor_update_every), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.width(48.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                BasicTextField(
                    text,
                    { typed ->
                        text = typed.filter(Char::isDigit).take(4)
                        intervalAfterTyping(seconds, text)?.let(onChange)
                    },
                    textStyle = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = leaveOnDone(),
                    singleLine = true,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            }
            SegmentedChoice(
                IntervalUnits,
                intervalUnit(seconds),
                { stringResource(intervalUnitName(it)) },
                Modifier.width(120.dp),
                contentPadding = PaddingValues(horizontal = 6.dp),
                compact = true,
            ) { onChange(intervalAfterUnit(seconds, it)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun Examples(command: Command, examples: List<ValueExample>, onPick: (name: String, command: Command) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.editor_value_examples), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            examples.forEach { example ->
                val name = stringResource(example.name)
                FilterChip(
                    selected = example.command.command == command.command,
                    onClick = { onPick(name, example.command) },
                    label = { Text(name) },
                )
            }
        }
    }
}
