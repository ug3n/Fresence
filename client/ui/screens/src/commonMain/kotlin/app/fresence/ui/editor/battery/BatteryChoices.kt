package app.fresence.ui.editor.battery

import app.fresence.card.geometry.GridKind
import app.fresence.ui.editor.OwnReadings
import app.fresence.ui.editor.togglingAccessory
import app.fresence.ui.editor.togglingBattery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Device
import fresence.content.v1.Layout
import okio.ByteString
import kotlin.time.Instant

class BatteryChoices(
    val devices: List<Device> = emptyList(),
    val unavailable: Set<ByteString> = emptySet(),
    val gone: Set<ByteString> = emptySet(),
    val lastSeen: Map<ByteString, Instant> = emptyMap(),
    val accessories: List<AccessoryOption> = emptyList(),
) {
    val isEmpty: Boolean get() = devices.isEmpty() && accessories.isEmpty()
}

internal fun OwnReadings.batteryChoices(battery: BatteryTile, shown: Layout, kind: GridKind, index: Int, now: Instant): BatteryChoices {
    val gone = batteryGone(battery)
    return BatteryChoices(
        devices = batteryDevices + gone,
        unavailable = batteryDevices.map { it.device_id }.filterTo(mutableSetOf()) { shown.togglingBattery(kind, index, it) == null },
        gone = gone.mapTo(mutableSetOf()) { it.device_id },
        lastSeen = batteryLastSeen(now),
        accessories = accessoryOptions(battery, now) { shown.togglingAccessory(kind, index, it) == null },
    )
}
