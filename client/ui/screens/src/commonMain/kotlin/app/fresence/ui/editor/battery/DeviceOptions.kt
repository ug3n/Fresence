package app.fresence.ui.editor.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.DeviceKindGlyph
import app.fresence.card.tile.deviceKindName
import app.fresence.card.tile.sourceName
import app.fresence.model.DeviceId
import app.fresence.model.mayRead
import app.fresence.model.scene.DeviceInput
import app.fresence.ui.editor.Field
import app.fresence.ui.editor.OwnReadings
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_battery_keeps_one
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.time.shortSpanText
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

internal class DeviceOption(
    val name: String,
    val kind: Any,
    val on: Boolean,
    val gone: Boolean,
    val unavailable: Boolean = false,
    val lastSeen: Instant? = null,
    val glyph: @Composable () -> Unit,
    val toggle: () -> Unit,
)

@Composable
internal fun DeviceOptions(options: List<DeviceOption>, many: Boolean = true, isEnabled: (DeviceOption) -> Boolean) {
    val shown = options.filter { it.on }.toSet()
    val bare = options.distinctBy { it.kind }.size == options.size && options.none { it.lastSeen != null }
    SegmentedChoice(
        options,
        shown.firstOrNull() ?: options.first(),
        { it.name },
        multi = shown.takeIf { many || it.isEmpty() },
        item = { DeviceOptionLabel(it, bare) },
        isEnabled = isEnabled,
    ) { it.toggle() }
}

@Composable
private fun DeviceOptionLabel(option: DeviceOption, bare: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        option.glyph()
        if (!bare) {
            val seen = option.lastSeen?.let { at ->
                shortSpanText(derivedAtMinute(at) { now -> now - at }).replace(" ", "")
            }
            Text(option.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            seen?.let { Text("· $it", maxLines = 1, softWrap = false) }
        }
    }
}

@Composable
internal fun DeviceReason(reason: StringResource) {
    Text(
        stringResource(reason),
        Modifier.padding(horizontal = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The devices one input of an own tile is read from; nothing while there is no other device to choose. */
@Composable
internal fun InputDevices(input: DeviceInput, chosen: List<ElementRef>?, readings: OwnReadings, onChange: (List<ElementRef>) -> Unit) {
    val from = chosen ?: listOfNotNull(readings.currentDevice?.let { ElementRef(element = input.reading, device = it.bytes) })
    val having = readings.having(input.reading)
    val shown = from.filter { it.element == input.reading }.map { it.device }.distinct()
    val gone = shown.filter { id -> having.none { it.device_id == id } }.map(readings::named)
    val options = (having + gone).map { device ->
        val ref = ElementRef(element = input.reading, device = device.device_id)
        val on = ref.device in shown
        DeviceOption(
            name = device.name.ifBlank { deviceKindName(device.kind) },
            kind = device.kind,
            on = on,
            gone = device in gone,
            glyph = { DeviceKindGlyph(device.kind) },
            toggle = {
                onChange(
                    when {
                        !input.many -> listOf(ref)
                        on -> from.filterNot { it.device == ref.device && it.element == ref.element }
                        else -> from + ref
                    },
                )
            },
        )
    }
    if (options.size < 2) return
    val live = options.count { it.on && !it.gone }
    fun enabled(option: DeviceOption) = !input.many || !option.on || live > if (option.gone) 0 else 1
    Field(input.label.ifBlank { sourceName(input.reading) }) {
        DeviceOptions(options, input.many) { enabled(it) }
        if (options.any { !enabled(it) }) DeviceReason(Res.string.editor_battery_keeps_one)
    }
}

private fun OwnReadings.having(reading: String): List<Device> = listed.filter { DeviceId(it.device_id) in active && it.kind.mayRead(reading) }

private fun OwnReadings.named(id: ByteString): Device = listed.firstOrNull { it.device_id == id } ?: Device(device_id = id)
