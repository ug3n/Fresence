package app.fresence.ui.editor.battery

import app.fresence.card.geometry.GridKind
import app.fresence.model.ACCESSORY_PREFIX
import app.fresence.ui.editor.OwnReadings
import app.fresence.ui.editor.togglingAccessory
import app.fresence.ui.editor.togglingBattery
import app.fresence.ui.platform.Accessories
import fresence.content.v1.BatteryTile
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import okio.ByteString
import kotlin.time.Instant

class BatteryChoices(
    val devices: List<Device> = emptyList(),
    val unavailable: Set<ByteString> = emptySet(),
    val gone: Set<ByteString> = emptySet(),
    val lastSeen: Map<ByteString, Instant> = emptyMap(),
    val accessories: List<AccessoryOption> = emptyList(),
    val adder: AccessoryAdder? = null,
) {
    val isEmpty: Boolean get() = devices.isEmpty() && accessories.isEmpty() && adder == null
}

internal fun OwnReadings.batteryChoices(battery: BatteryTile, shown: Layout, kind: GridKind, index: Int, now: Instant, found: Accessories?): BatteryChoices {
    fun refused(accessory: ElementRef) = accessory !in battery.accessories && shown.togglingAccessory(kind, index, accessory) == null
    val gone = batteryGone(battery)
    val device = currentDevice?.bytes
    val off = batteryDevices.map { it.device_id } - battery.devices.toSet()
    return BatteryChoices(
        devices = batteryDevices + gone,
        unavailable = off.filterTo(mutableSetOf()) { shown.togglingBattery(kind, index, it) == null },
        gone = gone.mapTo(mutableSetOf()) { it.device_id },
        lastSeen = batteryLastSeen(now),
        accessories = accessoryOptions(battery, now) { refused(it) },
        adder = if (device == null || found == null) null else AccessoryAdder(found, device, hasRoom = !refused(ElementRef(ACCESSORY_PREFIX, device))),
    )
}
