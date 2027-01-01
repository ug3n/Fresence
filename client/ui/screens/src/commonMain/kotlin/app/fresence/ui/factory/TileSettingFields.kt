package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.TileSettingField
import app.fresence.ui.layer.OnKeyboardClose
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.leaveOnDone
import app.fresence.uikit.pressable
import fresence.content.v1.FieldValue
import kotlin.math.abs
import kotlin.math.roundToLong

private const val TEXT_CHARS_MOST = 200
private const val KEY_BYTES_UNDER = 800
private const val WHOLE_UP_TO = 1e15

private val RowShape = RoundedCornerShape(18.dp)
private val LabelWidthMost = 160.dp

/**
 * What the owner fills in for a program on this device; `onSet` with null takes the value back. A date, a time and a
 * place are picked by what `picker` draws.
 */
@Composable
internal fun TileSettingFields(
    fields: List<TileSettingField>,
    onSet: (name: String, value: FieldValue?) -> Unit,
    modifier: Modifier = Modifier,
    picker: @Composable (TileSettingField, FieldValue?, (FieldValue) -> Unit) -> Unit,
) {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        for (field in fields) {
            key(field.name, field.type) {
                val set by rememberUpdatedState { value: FieldValue? -> onSet(field.name, value) }
                when (field.type) {
                    "switch", "choice", "date", "time", "place" -> PickedSetting(field, { set(it) }, picker)
                    else -> TypedSettingRow(field) { set(it) }
                }
            }
        }
    }
}

@Composable
private fun PickedSetting(
    field: TileSettingField,
    onSet: (FieldValue) -> Unit,
    picker: @Composable (TileSettingField, FieldValue?, (FieldValue) -> Unit) -> Unit,
) {
    var value by remember(field.value) { mutableStateOf(field.value) }
    val set = { next: FieldValue ->
        value = next
        onSet(next)
    }
    when (field.type) {
        "switch" -> SwitchRow(field.label, value?.on == true, { set(FieldValue(on = it)) })
        "choice" -> ChoiceSetting(field, value?.choice.orEmpty()) { set(FieldValue(choice = it)) }
        else -> picker(field, value, set)
    }
}

@Composable
private fun ChoiceSetting(field: TileSettingField, selected: String, onSelect: (String) -> Unit) {
    if (field.choices.isEmpty()) return
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        if (field.choices.values.all { it.length <= 2 || it.toDoubleOrNull() != null }) {
            Text(
                field.label,
                Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SegmentedChoice(
            field.choices.keys.toList(),
            selected,
            label = { field.choices[it].orEmpty() },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = field.label },
            onSelect = onSelect,
        )
    }
}

/** What a typed field shows after it was left, and what is stored for it; a null `value` removes the setting. */
internal class TypedSetting(val text: String, val value: FieldValue?)

internal fun TileSettingField.typed(text: String): TypedSetting? {
    val typed = text.trim()
    if (typed.isEmpty()) return TypedSetting("", null)
    return when (type) {
        "number" -> typed.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.let {
            val kept = it.coerceAtLeast(min ?: -Double.MAX_VALUE).coerceAtMost(max ?: Double.MAX_VALUE)
            TypedSetting(numberText(kept), FieldValue(number = kept))
        }

        "key" -> TypedSetting(typed, FieldValue(key = typed))

        else -> TypedSetting(typed, FieldValue(text = typed))
    }
}

internal fun TileSettingField.capped(text: String): String {
    if (type != "key") return text.wholeCharsUpTo(TEXT_CHARS_MOST)
    var kept = text.wholeCharsUpTo(KEY_BYTES_UNDER - 1)
    while (kept.encodeToByteArray().size >= KEY_BYTES_UNDER) kept = kept.wholeCharsUpTo(kept.length - 1)
    return kept
}

private fun String.wholeCharsUpTo(most: Int): String {
    if (length <= most) return this
    return take(if (this[most - 1].isHighSurrogate()) most - 1 else most)
}

internal fun numberText(number: Double): String =
    if (abs(number) < WHOLE_UP_TO && number == number.roundToLong().toDouble()) number.roundToLong().toString() else number.toString()

/** A hint in words stands for no amount, so a unit beside it would say nothing. */
internal fun TileSettingField.showsUnit(focused: Boolean, typed: String): Boolean =
    unit.isNotEmpty() && (focused || typed.isNotEmpty() || hint.none(Char::isLetter))

private val TileSettingField.text: String
    get() = when (type) {
        "number" -> value?.number?.let(::numberText)
        "key" -> value?.key
        else -> value?.text
    }.orEmpty()

/** The text of a typed setting; a stored value that arrives replaces it only while nobody has changed it. */
internal class SettingDraft(stored: String) {
    var text by mutableStateOf(stored)
    private var kept = stored
    private var seen = stored

    fun arrived(stored: String) {
        if (stored == seen) return
        seen = stored
        if (text == kept) text = stored
        kept = stored
    }

    /** What to store on leaving the field; null when there is nothing new. */
    fun leave(field: TileSettingField): TypedSetting? {
        if (text == kept) return null
        val typed = field.typed(text)
        text = typed?.text ?: kept
        if (typed == null || typed.text == kept) return null
        kept = typed.text
        return typed
    }
}

/** The text is stored when the field is left, by any way out, and not as it is typed. */
@Composable
private fun TypedSettingRow(field: TileSettingField, onSet: (FieldValue?) -> Unit) {
    val stored = field.text
    val draft = remember { SettingDraft(stored) }
    SideEffect { draft.arrived(stored) }
    var focused by remember { mutableStateOf(false) }
    val commit by rememberUpdatedState {
        draft.leave(field)?.let { onSet(it.value) }
        Unit
    }
    DisposableEffect(Unit) { onDispose { commit() } }
    val focus = LocalFocusManager.current
    if (focused) OnKeyboardClose { focus.clearFocus() }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface, textAlign = TextAlign.End)
    val secret = field.type == "key"
    BasicTextField(
        draft.text,
        { draft.text = field.capped(it) },
        Modifier
            .fillMaxWidth()
            .onFocusChanged {
                if (focused && !it.isFocused) commit()
                focused = it.isFocused
            }
            .semantics { contentDescription = field.label },
        textStyle = style,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = !secret,
            keyboardType = when (field.type) {
                "number" -> KeyboardType.Decimal
                "key" -> KeyboardType.Password
                else -> KeyboardType.Text
            },
            imeAction = ImeAction.Done,
        ),
        keyboardActions = leaveOnDone(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { inner ->
            SettingRow(field.label, Modifier.clip(RowShape).background(colors.surfaceContainerHighest)) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), propagateMinConstraints = true) {
                        if (draft.text.isEmpty()) Hint(field.hint)
                        inner()
                    }
                    if (field.showsUnit(focused, draft.text)) {
                        Text(field.unit, color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
            }
        },
    )
}

/** The row of a setting that is picked elsewhere; with no `value` it shows the hint. */
@Composable
internal fun PressedSettingRow(field: TileSettingField, value: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    SettingRow(field.label, modifier.clip(RowShape).background(colors.surfaceContainerHighest).pressable(onClick = onClick)) {
        if (value == null) {
            Hint(field.hint, Modifier.weight(1f))
        } else {
            Text(
                value,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.End,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SettingRow(label: String, modifier: Modifier = Modifier, value: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.widthIn(max = LabelWidthMost),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        value()
    }
}
