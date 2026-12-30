package app.fresence.ui.editor.battery

import app.fresence.model.AppModel
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.isAccessoryBattery
import app.fresence.model.toWire
import app.fresence.ui.editor.OwnReadings
import fresence.content.v1.Accessory
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Widget
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val EditorVisit = 1.days

class AccessoryOption(
    val ref: ElementRef,
    val name: String,
    val kind: String = "",
    val lastSeen: Instant? = null,
    val gone: Boolean = false,
    val unavailable: Boolean = false,
)

internal fun ownAccessories(model: AppModel, added: Map<ElementId, Element> = emptyMap()): Map<ElementRef, Element?> {
    val me = model.me ?: return emptyMap()
    val listed = (listOfNotNull(me.content.main_card) + me.content.room_cards.values).flatMap(Card::accessories)
    val ofCards = model.cards.values.mapNotNull { it[me.account]?.elements }
    val read = (ofCards + model.roomlessReadings + model.readingsElsewhere).flatMap { byDevice ->
        byDevice.flatMap { (device, elements) ->
            elements.filterKeys { isAccessoryBattery(it.value) }.map { (id, element) -> ElementRef(element = id.value, device = device.bytes) to element }
        }
    }.toMap()
    return listed.associateWith { null } + read + added.mapKeys { (id) -> ElementRef(element = id.value, device = me.device.bytes) }
}

/** A device dates its elements only when it publishes them, and an undated one resolves to nothing. */
internal fun Map<ElementId, Element>.observedAt(now: Instant): Map<ElementId, Element> =
    mapValues { (_, element) -> element.copy(observed_at = now.toWire(), valid_for = EditorVisit.toWire()) }

private fun Card.accessories(): List<ElementRef> = layout?.let { it.row + it.detail }.orEmpty().flatMap { it.battery?.accessories.orEmpty() }

/** A room gets only what its card lists, so the preview of one that does not list an accessory yet takes the reading from here. */
internal fun OwnReadings.withAccessories(found: Map<ElementRef, Element?>): OwnReadings {
    val missing = found.entries.mapNotNull { (ref, element) -> element?.let { Triple(DeviceId(ref.device), ElementId(ref.element), it) } }
        .filter { (device, id) -> elements[device]?.containsKey(id) != true }
        .groupBy({ it.first }) { it.second to it.third }
    return copy(accessories = found, elements = elements + missing.mapValues { (device, added) -> elements[device].orEmpty() + added })
}

/** An accessory turned off on its last tile stays a choice until the editor closes, or a wrong tap could not be taken back. */
internal fun OwnReadings.keepingAccessoriesOf(before: OwnReadings): OwnReadings =
    withAccessories(before.accessories + accessories.filter { (ref, element) -> element != null || ref !in before.accessories })

internal fun OwnReadings.accessoryOptions(battery: BatteryTile, now: Instant, unavailable: (ElementRef) -> Boolean): List<AccessoryOption> {
    val refs = (accessories.keys.filter { DeviceId(it.device) in active } + battery.accessories).distinct()
    val rows = accessoryRows(refs, now)
    return refs.map { ref ->
        val row = rows[ref]
        val accessory = accessories[ref]?.accessory ?: Accessory()
        AccessoryOption(ref, accessory.name, accessory.kind, row?.takeIf { it.offline }?.lastSeen, gone = row == null, unavailable = unavailable(ref))
    }
}

private fun OwnReadings.accessoryRows(refs: List<ElementRef>, now: Instant): Map<ElementRef, BatteryRow> =
    resolve(Layout(detail = listOf(Widget(battery = BatteryTile(accessories = refs)))), now).detail.firstOrNull()?.batteries.orEmpty()
        .mapNotNull { row -> row.accessory?.let { ElementRef(element = it.value, device = row.device.device.bytes) to row } }.toMap()
