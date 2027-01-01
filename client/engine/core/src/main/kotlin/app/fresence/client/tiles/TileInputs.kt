package app.fresence.client.tiles

import app.fresence.model.AccountContent
import app.fresence.model.PER_DEVICE
import app.fresence.model.TileReads
import app.fresence.model.drawingDevice
import app.fresence.model.isAccessoryBattery
import app.fresence.model.mayRead
import app.fresence.model.mixingDevice
import app.fresence.model.scene.DeviceInput
import app.fresence.model.tileReads
import app.fresence.model.toInstant
import fresence.content.v1.Accessory
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.TileChoice
import fresence.content.v1.TileProgram
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import kotlin.time.Instant

internal typealias ReadingsByDevice = Map<ByteString, Map<String, Element>>

/** What a program gets of one reading, when it was read, null when nothing says, and the accessory it is of, null for the device itself. */
internal class TileReading(val data: JsonObject, val readAt: Instant?, private val now: Long, val accessory: Accessory? = null) {
    val at: Long get() = readAt?.toEpochMilliseconds() ?: now
}

/** One source of an input: a device or the named `accessory` of it, and when it was read, null while nothing came. */
internal data class AppRead(val device: ByteString, val accessory: String? = null, val at: Instant? = null)

/**
 * `here` is the device that draws, null while the account does not list it; `choices` are the owner's, by input name;
 * `devices` are those of the account and `elsewhere` holds what the others sent: an element without a value from one that
 * has nothing now, no element from one that has not said. `senders` are the ids, in hex, of the devices whose app sends readings.
 */
internal data class TileInputs(
    val here: Device? = null,
    val choices: Map<String, TileChoice> = emptyMap(),
    val devices: List<Device> = emptyList(),
    val senders: Set<String> = emptySet(),
    val elsewhere: ReadingsByDevice = emptyMap(),
) {
    fun ownOnly(): TileInputs {
        val ofDevices = choices.mapValues { (_, choice) -> choice.copy(from = choice.from.filterNot { isAccessoryBattery(it.element) }) }
        val kept = ofDevices.filter { (input, choice) -> choices[input]?.from.isNullOrEmpty() || choice.from.any { it.device == here?.device_id } }
        return copy(choices = kept, devices = emptyList(), elsewhere = emptyMap())
    }

    /** The accessories of the device that draws, by the id of their element. */
    fun ownAccessories(): Set<String> = choices.values.flatMap { it.from }
        .filter { it.device == here?.device_id && isAccessoryBattery(it.element) }.mapTo(HashSet()) { it.element }

    /** The rows of a list input, null while nothing chosen has a reading. */
    fun rows(input: String, need: TileNeed, own: Map<String, Element>, dataOf: (Element?) -> TileReading?): JsonArray? {
        if (choices[input]?.from?.isEmpty() == true) return JsonArray(emptyList())
        val rows = parts(input, need, own, dataOf).mapNotNull { part -> part.read?.let { row(part.device, need.app.orEmpty(), it) } }
        return rows.takeIf { it.isNotEmpty() }?.let(::JsonArray)
    }

    /** The reading of the chosen device, this one's when nothing is chosen; null once the chosen device left the account. */
    fun single(input: String, need: TileNeed, own: Map<String, Element>, dataOf: (Element?) -> TileReading?): TileReading? =
        parts(input, need, own, dataOf).singleOrNull()?.read

    /** What [rows] and [single] are made of. An accessory nothing came of has no name to show, so it is left out. */
    fun reads(input: String, need: TileNeed, own: Map<String, Element>, dataOf: (Element?) -> TileReading?): List<AppRead> =
        parts(input, need, own, dataOf).filter { it.read != null || !isAccessoryBattery(it.element) }.mapNotNull { part ->
            part.device?.let { AppRead(it.device_id, part.read?.accessory?.name, part.read?.readAt) }
        }

    /** `read` is null while the device has not said. */
    private class Part(val device: Device?, val element: String, val read: TileReading?)

    /** The chosen elements of an input in their order, without those of a device that left the account. */
    private fun parts(input: String, need: TileNeed, own: Map<String, Element>, dataOf: (Element?) -> TileReading?): List<Part> {
        val reading = need.app.orEmpty()
        val chosen = choices[input]?.from
        if (chosen == null || chosen.isEmpty() && !need.many) return listOf(Part(here, reading, dataOf(own[reading])))
        val refs = if (need.many) chosen.filter { need.takes(it.element) } else listOf(chosen.first().copy(element = reading))
        return refs.mapNotNull { ref ->
            val other = other(ref.device)
            when {
                other != null -> Part(other, ref.element, elsewhere[ref.device]?.get(ref.element)?.let(dataOf))
                ref.device == here?.device_id -> Part(here, ref.element, dataOf(own[ref.element]))
                else -> null
            }
        }
    }

    /** When the newest reading behind [input] was observed, null when none says. */
    fun observedAt(input: String, reading: String, own: Map<String, Element>): Instant? {
        val chosen = choices[input]?.from ?: return own[reading]?.observed_at?.toInstant()
        return chosen.mapNotNull { ref ->
            val from = if (ref.device == here?.device_id) own else elsewhere[ref.device].orEmpty()
            from[ref.element]?.observed_at?.toInstant()
        }.maxOrNull()
    }

    /** The names of the devices an input is read from, this one's when nothing is chosen. */
    fun namesFor(input: String): List<String> {
        val chosen = choices[input]?.from ?: return listOfNotNull(here?.name)
        return chosen.mapNotNull { ref -> (other(ref.device) ?: here?.takeIf { it.device_id == ref.device })?.name }.distinct()
    }

    /** The names of the other devices an input is read from whose app is too old to send readings. */
    fun namesToUpdateFor(input: String): List<String> =
        choices[input]?.from.orEmpty().mapNotNull { other(it.device) }.filterNot { it.device_id.hex() in senders }.map { it.name }.distinct()

    private fun other(device: ByteString): Device? = devices.firstOrNull { it.device_id == device && device != here?.device_id }

    private fun row(device: Device?, reading: String, read: TileReading): JsonObject {
        val renamed = read.data.mapKeys { (key, _) -> if (key == DEVICE_NAME) reading else key }
        val about = mapOf(
            DEVICE_NAME to JsonPrimitive((read.accessory?.name ?: device?.name).orEmpty()),
            "kind" to JsonPrimitive((read.accessory?.kind ?: device?.kind?.let { word(it.name, "DEVICE_KIND_") }).orEmpty()),
            "at" to JsonPrimitive(read.at),
            "stale" to JsonPrimitive(read.accessory?.seen_at != null),
        )
        return JsonObject(renamed + about)
    }

    private companion object {
        const val DEVICE_NAME = "name"
    }
}

/** The first reading a tile with these needs cannot be drawn without, null when all are there. */
internal fun Map<String, TileNeed>.awaitedIn(own: Map<String, Element>, now: Long, inputs: TileInputs): TileStatus.AwaitsReading? =
    entries.firstOrNull { (name, need) -> needData(name, need, own, now, inputs) == null }
        ?.let { (name, need) -> TileStatus.AwaitsReading(need.app.orEmpty(), inputs.namesFor(name), inputs.namesToUpdateFor(name)) }

/** Whether readings of the account's other devices may fill its inputs: the data of a tile open to taps goes to the room. */
internal fun TileDeclaration.mixesDevices(): Boolean = needs.isNotEmpty() && !sendsData()

/** The inputs whose devices the user may choose. */
internal fun TileDeclaration.deviceInputs(): List<DeviceInput> {
    if (!mixesDevices()) return emptyList()
    return needs.mapNotNull { (name, need) ->
        need.app?.takeIf { it in PER_DEVICE }?.let { DeviceInput(name, need.label.orEmpty(), it, need.many, need.accessories) }
    }
}

/** A choice for an input the program no longer has is left out: the panel may still show the version before. */
internal fun TileProgram.choicesBy(devices: Map<String, List<ElementRef>>): Map<String, TileChoice> {
    val lines = choices.filterValues { it.isOfLine }
    val readings = choices - lines.keys
    if (readings.isEmpty()) return devices.mapValues { (_, from) -> TileChoice(from) } + lines
    return readings.mapValues { (input, held) -> held.copy(from = devices[input] ?: held.from) } + lines
}

/** It holds the computer of a shell line, not the devices of a reading. */
internal val TileChoice.isOfLine: Boolean get() = computer.size > 0

internal fun List<Device>.drawerOf(declared: TileDeclaration, preferred: ByteString): ByteString? {
    val shell = declared.lines.isNotEmpty()
    return if (declared.mixesDevices()) mixingDevice(preferred, shell, declared.app) else drawingDevice(preferred, shell, declared.app)
}

/** The readings its drawer has to have itself. */
internal fun List<Device>.readAtDrawer(declared: TileDeclaration, preferred: ByteString): List<String> {
    val byOne = drawingDevice(preferred, declared.lines.isNotEmpty(), declared.app) != null
    return if (byOne || !declared.mixesDevices()) declared.app else emptyList()
}

/**
 * The choices of a tile that `drawer` draws: what the owner had for an input of the same name, else the default. A tile
 * open to taps takes readings of its drawer itself only.
 */
private fun TileDeclaration.choicesOn(devices: List<Device>, drawer: ByteString, before: Map<String, TileChoice>): Map<String, TileChoice> {
    val from = if (sendsData()) devices.filter { it.device_id == drawer } else devices
    return needs.filterValues { it.app in PER_DEVICE }.mapValues { (name, declared) ->
        val need = if (sendsData()) declared.copy(accessories = false) else declared
        before[name]?.keptFor(need, from) ?: need.defaultChoice(from, drawer)
    }
}

// An optional reading binds the tile too: two drawers would show two of them in turn.
internal fun TileDeclaration.reads(): TileReads = tileReads(lines.firstOrNull(), readings.toList())

/** `drawer` is null for a tile that any device may draw, and for a shell line while no computer is known to run it. */
internal class TileBinding(private val declared: TileDeclaration, private val here: ByteString, val drawer: ByteString?) {
    /** `owner` is the computer that has the lines without a stored one: placing the tile on another computer moves no line. */
    fun choicesIn(held: AccountContent, before: Map<String, TileChoice>, owner: ByteString? = null): Map<String, TileChoice> =
        declared.choicesOn(held.devices, drawer ?: here, before) + declared.linesKept(before, owner)
}

private fun TileDeclaration.linesKept(before: Map<String, TileChoice>, owner: ByteString?): Map<String, TileChoice> = buildMap {
    for (input in needs.filterValues { it.shell != null }.keys) {
        val kept = before[input]?.takeIf { it.isOfLine } ?: owner?.let { TileChoice(computer = it) }
        if (kept != null) put(input, kept)
    }
}

/** How a tile put or placed on the device `here` is bound in the account. */
internal fun TileDeclaration.boundIn(held: AccountContent, here: ByteString, hasShell: Boolean): TileBinding {
    val preferred = when (reads()) {
        TileReads.ANY -> here.takeIf { lookOf != null }
        TileReads.SHELL -> if (hasShell) here else held.tile_agent?.device?.takeIf { it.size > 0 }
        TileReads.PER_DEVICE -> here
    }
    return TileBinding(this, here, preferred?.let { held.devices.drawerOf(this, it) ?: it })
}

private fun TileChoice.keptFor(need: TileNeed, devices: List<Device>): TileChoice? {
    val ofThisReading = from.filter { need.takes(it.element) }
    if (ofThisReading.isEmpty() && from.isNotEmpty()) return null
    val present = ofThisReading.filter { ref -> devices.any { it.device_id == ref.device } }
    return if (need.many) copy(from = present) else present.firstOrNull()?.let { copy(from = listOf(it)) }
}

private fun TileNeed.takes(element: String) = element == app || accessories && isAccessoryBattery(element)

private fun TileNeed.defaultChoice(devices: List<Device>, drawer: ByteString): TileChoice {
    val having = devices.filter { it.kind.mayRead(app.orEmpty()) }.map { it.device_id }.sortedBy { it != drawer }
    val chosen = if (many) having else listOf(having.firstOrNull() ?: drawer)
    return TileChoice(from = chosen.map { ElementRef(element = app.orEmpty(), device = it) })
}
