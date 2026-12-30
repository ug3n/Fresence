package app.fresence.client.tiles

import app.fresence.client.collect.COMMAND_PREFIX
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.RoomElements
import app.fresence.model.BATTERY_ROWS_MAX
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.boundRefs
import app.fresence.model.scene.Fact
import app.fresence.model.scene.LookValue
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.batteryTileSizes
import app.fresence.model.scene.computerTileSizes
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookRows
import app.fresence.model.scene.lookValue
import app.fresence.model.scene.measureTileSizes
import app.fresence.model.scene.offAt
import fresence.content.v1.App
import fresence.content.v1.Device
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fraction
import fresence.content.v1.LookRows
import fresence.content.v1.Sleep
import fresence.content.v1.Steps
import fresence.content.v1.TextValue
import fresence.content.v1.Uptime
import fresence.content.v1.Value
import fresence.content.v1.Widget
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The newest readings of each device of the account, live or not; `listed` are the devices a row with no chosen one may take. */
internal data class AccountReadings(val devices: Map<DeviceId, Map<ElementId, Element>>, val listed: List<Device> = emptyList())

/** Null while `own` is: nothing seen in incognito gets into a look. Other devices are read as they sent to the rooms. */
internal fun accountReadings(shown: Flow<IdentityState>, own: Flow<Map<String, Element>?>, delivered: Flow<RoomElements>): Flow<AccountReadings?> =
    combine(shown, own, delivered) { id, here, rooms ->
        if (id !is IdentityState.Ready || here == null) return@combine null
        val sent = rooms.values.mapNotNull { it[id.account] }.flatMap { it.entries }.groupBy({ it.key }, { it.value.values })
        val mine = here.mapKeys { ElementId(it.key) }
        AccountReadings(sent.mapValues { (_, held) -> newest(held.flatten()) } + (id.device to mine), id.content.devices)
    }.distinctUntilChanged()

private fun newest(held: List<Element>): Map<ElementId, Element> =
    held.filter { it.observed_at != null }.sortedBy { instantOf(checkNotNull(it.observed_at)) }.associateBy { ElementId(it.id) }

/** One moment of what a look is drawn from, so that the hash in its drawing is of the values its program got. */
internal class LookInput(val rows: LookRows, private val held: List<Element>, private val at: Instant) {
    /** What the program gets: a row for each reading the tile shows, in the order of the tile. */
    fun data(devices: List<Device>): JsonObject = lookData(
        rows.refs.zip(held).mapNotNull { (ref, element) ->
            when (val value = element.lookValue(at)) {
                null -> null
                is LookValue.Load -> loadRow(ref.element, value)
                is LookValue.Facts -> factsRow(if (ref.element.startsWith(COMMAND_PREFIX)) COMMAND else ref.element, value)
                is LookValue.Charge -> {
                    val device = devices.firstOrNull { it.device_id == ref.device }
                    val name = element.accessory?.name ?: device?.name
                    val kind = element.accessory?.kind ?: device?.kind?.let { word(it.name, "DEVICE_KIND_") }
                    chargeRow(name.orEmpty(), kind.orEmpty(), value)
                }
            }
        },
    )
}

internal const val LOOK_ROWS = "rows"

internal fun lookData(rows: List<JsonObject>) = JsonObject(mapOf(LOOK_ROWS to JsonArray(rows)))

private fun chargeRow(name: String, kind: String, value: LookValue.Charge): JsonObject = buildJsonObject {
    put("name", name)
    put("kind", kind)
    value.level?.let { put("level", it) }
    put("charging", value.charging)
    put("stale", value.off)
}

private fun loadRow(kind: String, value: LookValue.Load): JsonObject = buildJsonObject {
    put("kind", kind)
    put("load", value.load)
    put("stale", value.off)
}

private const val COMMAND = "command"

private fun factsRow(kind: String, value: LookValue.Facts): JsonObject = buildJsonObject {
    put("kind", kind)
    value.named.forEach { (name, fact) ->
        when (fact) {
            null -> Unit
            is Fact.Words -> put(name, fact.text)
            is Fact.Whole -> put(name, fact.number)
            is Fact.Wholes -> put(name, JsonArray(fact.numbers.map(::JsonPrimitive)))
            is Fact.Moment -> put(name, fact.epochSeconds.seconds.inWholeMilliseconds)
        }
    }
    put("stale", value.off)
}

/** A row the check draws a look with. The levels in one look are apart from each other and from both of [PROBED_LEVELS]. */
internal sealed interface SampleRow {
    val kind: String

    /** Whether a look has to show another value of the row in another way. */
    val probed: Boolean get() = true

    fun data(now: Instant, at: Int? = null): JsonObject

    fun off(now: Instant): JsonObject
}

private class SampleCharge(private val called: String, override val kind: String, private val level: Int, private val charging: Boolean = false) : SampleRow {
    override fun data(now: Instant, at: Int?) = chargeRow(called, kind, LookValue.Charge(at ?: level, charging, off = false))

    override fun off(now: Instant) = chargeRow(called, kind, LookValue.Charge(null, charging = false, off = true))
}

private class SampleLoad(override val kind: String, private val load: Int) : SampleRow {
    override fun data(now: Instant, at: Int?) = loadRow(kind, LookValue.Load(at ?: load, off = false))

    override fun off(now: Instant) = loadRow(kind, LookValue.Load(load, off = true))
}

private val SampleCharges = listOf(
    SampleCharge("ThinkPad X1", "laptop", 62, charging = true),
    SampleCharge("Pixel 9 Pro", "phone", 38),
    SampleCharge("WH-1000XM5", "headphones", 74),
    SampleCharge("MX Master 3S", "mouse", 51),
)

/** A row with one reading, made by the function the drawer uses; `at` stands for whatever the reading is about. */
private class SampleFacts(
    override val kind: String,
    private val level: Int,
    override val probed: Boolean = true,
    private val reading: (at: Int, now: Instant) -> Element,
) : SampleRow {
    override fun data(now: Instant, at: Int?) = row(now, at ?: level, readAt = now)

    override fun off(now: Instant) = row(now, level, readAt = now - 1.hours)

    private fun row(now: Instant, at: Int, readAt: Instant) =
        factsRow(kind, reading(at, now).copy(observed_at = wireOf(readAt), valid_for = wireDuration(1.hours)).lookValue(now) as LookValue.Facts)
}

private val Cpu = SampleLoad("cpu", 34)
private val Memory = SampleLoad("memory", 61)
private val Disk = SampleLoad("disk", 47)

private val SampleReadings = listOf(
    Cpu,
    Memory,
    Disk,
    SampleFacts("uptime", 40) { at, now -> Element(uptime = Uptime(since = wireOf(now - at.hours))) },
    SampleFacts("steps", 42) { at, _ -> Element(steps = Steps(count = at * 100, goal = 8000, per_hour = List(12) { hour -> hour * at })) },
    SampleFacts("sleep", 72) { at, _ -> Element(sleep = Sleep(duration = wireDuration(at.minutes * 6), past_minutes = listOf(430, 395, 460))) },
    SampleFacts("app", 7) { at, _ -> Element(app = App(name = "Visual Studio Code $at")) },
    SampleFacts("dnd", 45, probed = false) { at, now -> Element(dnd = Dnd(until = wireOf(now + at.minutes))) },
    SampleFacts(COMMAND, 64) { at, _ -> Element(value_ = Value(fraction = Fraction(label = TextValue(text = "$at of 100"), fill = at / 100f))) },
)

/** What the check draws a look of the built-in tile `of` with: every set of rows that tile allows, by name. */
internal enum class LookSamples(val of: String, val sets: Map<String, List<SampleRow>>, val sizes: (rows: Int) -> List<TileSize>) {
    BATTERY("battery", (1..BATTERY_ROWS_MAX).associate { "$it" to SampleCharges.take(it) }, ::batteryTileSizes),
    COMPUTER(
        "computer",
        listOf(listOf(Cpu, Memory), listOf(Cpu, Disk), listOf(Memory, Disk), listOf(Cpu, Memory, Disk)).associateBy { set -> set.joinToString { it.kind } },
        ::computerTileSizes,
    ),
    MEASURE("measure", SampleReadings.associate { it.kind to listOf(it) }, ::measureTileSizes),
    ;

    /** A look of one reading is made for the reading its own sample names, the others for every set of rows. */
    fun setsLike(sample: List<JsonObject>): Map<String, List<SampleRow>> {
        if (this != MEASURE) return sets
        val kind = (sample.singleOrNull()?.get("kind") as? JsonPrimitive)?.contentOrNull
        return sets.filterKeys { it == kind }
    }
}

internal val TileDeclaration.lookSamples: LookSamples? get() = LookSamples.entries.firstOrNull { it.of == lookOf }

internal fun Widget.lookSample(now: Instant): LookSample? {
    val (look, rows) = battery?.let { LookSamples.BATTERY to SampleCharges.take((it.devices.size + it.accessories.size).coerceIn(1, BATTERY_ROWS_MAX)) }
        ?: computer?.let { LookSamples.COMPUTER to listOf(Cpu, Memory, Disk).filter { row -> row.kind in it.elements } }
        ?: measure?.let { lookRefs?.single() }?.let { ref ->
            val kind = if (ref.element.startsWith(COMMAND_PREFIX)) COMMAND else ref.element
            LookSamples.MEASURE to SampleReadings.filter { it.kind == kind }.ifEmpty { return null }
        }
        ?: return null
    return LookSample(look.of, lookData(rows.map { it.data(now) }))
}

/** A drawing that stays the same with a row at either of these does not show the row. */
internal val PROBED_LEVELS = listOf(3, 98)

/** Follows the rows of a look, with a new moment when one of them goes off; null while a row has no reading. */
internal fun Flow<AccountReadings?>.lookInputs(refs: List<ElementRef>, now: () -> Instant): Flow<LookInput?> = transformLatest { readings ->
    fun held(ref: ElementRef) = readings?.devices?.get(DeviceId(ref.device))?.get(ElementId(ref.element))
    val candidates = refs.flatMap { ref ->
        if (ref.device.size != 0) listOfNotNull(held(ref)) else readings?.devices.orEmpty().values.mapNotNull { it[ElementId(ref.element)] }
    }
    while (true) {
        val at = now()
        val bound = readings?.let { boundRefs(refs, it.listed, it.devices, at) }
        emit(bound?.let { lookRows(it, at, ::held) }?.let { rows -> LookInput(rows, rows.refs.mapNotNull(::held), at) })
        val goesOff = candidates.mapNotNull { it.offAt }.filter { it > at }.minOrNull() ?: awaitCancellation()
        delay(goesOff - at)
    }
}
