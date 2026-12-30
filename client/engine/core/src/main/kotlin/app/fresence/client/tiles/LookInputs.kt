package app.fresence.client.tiles

import app.fresence.client.crypto.instantOf
import app.fresence.client.delivery.publish.expiry
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.RoomElements
import app.fresence.model.BATTERY_ROWS_MAX
import app.fresence.model.DeviceId
import app.fresence.model.scene.LookValue
import app.fresence.model.scene.lookRows
import app.fresence.model.scene.lookValue
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.Widget
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** The newest readings of each device of the account, live or not. */
internal data class AccountReadings(val devices: Map<DeviceId, Map<String, Element>>)

/** Null while `own` is: nothing seen in incognito gets into a look. Other devices are read as they sent to the rooms. */
internal fun accountReadings(shown: Flow<IdentityState>, own: Flow<Map<String, Element>?>, delivered: Flow<RoomElements>): Flow<AccountReadings?> =
    combine(shown, own, delivered) { id, here, rooms ->
        if (id !is IdentityState.Ready || here == null) return@combine null
        val sent = rooms.values.mapNotNull { it[id.account] }.flatMap { it.entries }.groupBy({ it.key }, { it.value.values })
        AccountReadings(sent.mapValues { (_, held) -> newest(held.flatten()) } + (id.device to here))
    }.distinctUntilChanged()

private fun newest(held: List<Element>): Map<String, Element> =
    held.filter { it.observed_at != null }.sortedBy { instantOf(checkNotNull(it.observed_at)) }.associateBy { it.id }

/** One moment of what a look is drawn from, so that the hash in its drawing is of the values its program got. */
internal class LookInput(val rows: LookRows, private val held: List<Element>, private val at: Instant) {
    /** What the program gets: a row for each device and accessory the tile shows, in the order of the tile. */
    fun data(devices: List<Device>): JsonObject = lookData(
        rows.refs.zip(held).mapNotNull { (ref, element) ->
            val device = devices.firstOrNull { it.device_id == ref.device }
            val name = element.accessory?.name ?: device?.name
            val kind = element.accessory?.kind ?: device?.kind?.let { word(it.name, "DEVICE_KIND_") }
            element.lookValue(at)?.let { lookRow(name.orEmpty(), kind.orEmpty(), it) }
        },
    )
}

internal const val LOOK_ROWS = "rows"

internal fun lookData(rows: List<JsonObject>) = JsonObject(mapOf(LOOK_ROWS to JsonArray(rows)))

internal fun lookRow(name: String, kind: String, value: LookValue): JsonObject = buildJsonObject {
    put("name", name)
    put("kind", kind)
    value.level?.let { put("level", it) }
    put("charging", value.charging)
    put("stale", value.off)
}

/** The rows the check draws a look with. The levels are apart from each other and from both of [PROBED_LEVELS]. */
internal enum class SampleRow(private val called: String, private val kind: String, private val level: Int, private val charging: Boolean = false) {
    LAPTOP("ThinkPad X1", "laptop", 62, charging = true),
    PHONE("Pixel 9 Pro", "phone", 38),
    HEADPHONES("WH-1000XM5", "headphones", 74),
    MOUSE("MX Master 3S", "mouse", 51),
    ;

    fun data(at: Int = level) = lookRow(called, kind, LookValue(at, charging, off = false))

    fun off() = lookRow(called, kind, LookValue(null, charging = false, off = true))
}

internal fun Widget.lookSample(): LookSample? = battery?.let { tile ->
    val rows = (tile.devices.size + tile.accessories.size).coerceIn(1, BATTERY_ROWS_MAX)
    LookSample("battery", lookData(SampleRow.entries.take(rows).map { it.data() }))
}

/** A drawing that stays the same with a row at either of these does not show the row. */
internal val PROBED_LEVELS = listOf(3, 98)

/** Follows the rows of a look, with a new moment when one of them goes off; null while a row has no reading. */
internal fun Flow<AccountReadings?>.lookInputs(refs: List<ElementRef>, now: () -> Instant): Flow<LookInput?> = transformLatest { readings ->
    fun held(ref: ElementRef) = readings?.devices?.get(DeviceId(ref.device))?.get(ref.element)
    while (true) {
        val at = now()
        emit(lookRows(refs, at, ::held)?.let { rows -> LookInput(rows, refs.mapNotNull(::held), at) })
        val goesOff = refs.mapNotNull { held(it)?.expiry }.filter { it > at }.minOrNull() ?: awaitCancellation()
        delay(goesOff - at)
    }
}
