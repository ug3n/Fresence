package app.fresence.client.tiles

import app.fresence.model.PER_DEVICE
import app.fresence.model.isAccessoryBattery
import app.fresence.model.mayRead
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.TileChoice
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString

/** `here` is the device that draws, null while the account does not list it; `choices` are the owner's, by input name. */
internal data class TileInputs(val here: Device? = null, val choices: Map<String, TileChoice> = emptyMap()) {

    /** The rows of a list input, null while no chosen device has a reading. */
    fun rows(input: String, reading: String, own: JsonObject?, at: Long): JsonArray? {
        val chosen = choices[input]?.from
        if (chosen?.isEmpty() == true) return JsonArray(emptyList())
        val ownChosen = chosen == null || chosen.any { it.device == here?.device_id && it.element == reading }
        return own?.takeIf { ownChosen }?.let { JsonArray(listOf(row(reading, it, at))) }
    }

    private fun row(reading: String, data: JsonObject, at: Long): JsonObject {
        val renamed = data.mapKeys { (key, _) -> if (key == DEVICE_NAME) reading else key }
        val device = mapOf(
            DEVICE_NAME to JsonPrimitive(here?.name.orEmpty()),
            "kind" to JsonPrimitive(here?.kind?.let { word(it.name, "DEVICE_KIND_") }.orEmpty()),
            "at" to JsonPrimitive(at),
            "stale" to JsonPrimitive(false),
        )
        return JsonObject(renamed + device)
    }

    private companion object {
        const val DEVICE_NAME = "name"
    }
}

/** The choices of a tile that `drawer` draws: what the owner had for an input of the same name, else the default. */
internal fun TileDeclaration.choicesOn(devices: List<Device>, drawer: ByteString, before: Map<String, TileChoice>): Map<String, TileChoice> =
    needs.filterValues { it.app in PER_DEVICE }.mapValues { (name, need) -> before[name]?.keptFor(need, devices) ?: need.defaultChoice(devices, drawer) }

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
