package app.fresence.client.tiles.check

import app.fresence.client.tiles.TileDeclaration
import app.fresence.client.tiles.TileLook
import app.fresence.client.tiles.TilePlace
import app.fresence.client.tiles.TileSetting
import app.fresence.client.tiles.toSettingJson
import app.fresence.model.scene.TileSize
import app.fresence.protocol.TILE_RECORD_TEXT_MAX_CHARS
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.TileArt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.max

private const val LAST_MINUTE = 24 * 60 - 1
private const val UNBOUNDED_TIMES = 10
private val NONE = JsonObject(emptyMap())
private val FAR_DATES = listOf(Date(2000, 1, 1), Date(2099, 12, 31))

/** A knob or a setting at one of its ends, every other one as the program has it. */
internal class OptionEnd(name: String, value: JsonElement, ofKnobs: Boolean, setTo: String, val bounded: Boolean) {
    private val set = JsonObject(mapOf(name to value))
    val knobs = if (ofKnobs) set else NONE
    val settings = if (ofKnobs) NONE else set
    val words = "$name is $setTo"
}

private class TileOption(val finding: TileLook.UnchangedByOption, val asked: Boolean, val ends: List<OptionEnd>)

/** What a drawing of the check is made with; null [living] leaves it to the program, null [data] is the sample. */
internal class EndInput(val end: OptionEnd?, val data: JsonObject? = null, val living: Boolean? = null)

/** Draws a tile with each knob and setting at its ends and finds the ones that change nothing. */
internal class TileEnds(
    private val declared: TileDeclaration,
    private val sizes: List<TileSize>,
    private val states: Collection<JsonObject>,
    private val draw: suspend (TilePlace, EndInput) -> TileArt?,
    private val look: (TilePlace, TileArt) -> Unit,
    private val added: suspend (OptionEnd?) -> List<JsonObject?>,
) {
    suspend fun unchanged(): List<TileLook.UnchangedByOption> = declared.options()
        .filter { it.ends.isNotEmpty() }
        .filterNot { changesTheSample(it) || it.asked || changesAnotherState(it) || changesAnAdd(it) }
        .map { it.finding }

    private suspend fun changesTheSample(option: TileOption): Boolean {
        var changed = false
        for (size in sizes) {
            val before = draw(TilePlace(size, living = true, state = null), EndInput(end = null, living = true))
            for (end in option.ends) {
                val place = TilePlace(size, living = true, end.words)
                val after = draw(place, EndInput(end, living = true))
                if (after != null && end.bounded) look(place, after)
                if (after == null || after != before) changed = true
            }
        }
        return changed
    }

    private suspend fun changesAnotherState(option: TileOption): Boolean {
        for (data in listOf(null) + states) {
            for (size in sizes) {
                val before = draw(TilePlace(size, living = false, state = null), EndInput(end = null, data))
                for (end in option.ends) {
                    if (draw(TilePlace(size, living = false, end.words), EndInput(end, data)) != before) return true
                }
            }
        }
        return false
    }

    private suspend fun changesAnAdd(option: TileOption): Boolean {
        val before = added(null)
        return option.ends.any { added(it) != before }
    }
}

private fun TileDeclaration.options(): List<TileOption> {
    val asked = needs.values.flatMap { it.uses }.toSet()
    return knobs.map { (name, spec) ->
        TileOption(TileLook.UnchangedByOption(name, ofKnobs = true), asked = false, knobEnds(name, spec as? JsonObject ?: NONE))
    } + settings.map { (name, setting) ->
        TileOption(TileLook.UnchangedByOption(name, ofKnobs = false), name in asked, setting.ends(name))
    }
}

private fun knobEnds(name: String, spec: JsonObject): List<OptionEnd> {
    fun end(value: JsonPrimitive) = OptionEnd(name, value, ofKnobs = true, value.content, bounded = true)
    val value = spec["value"] as? JsonPrimitive
    val choices = spec["choice"] as? JsonArray
    val number = value?.takeUnless { it.isString }?.doubleOrNull
    return when {
        choices != null -> choices.filterIsInstance<JsonPrimitive>().map(::end)
        value?.isString == false && value.booleanOrNull != null -> listOf(false, true).map { end(JsonPrimitive(it)) }
        number != null -> listOf(spec["min"] ?: JsonPrimitive(0), spec["max"] ?: value).filterIsInstance<JsonPrimitive>().map(::end)
        else -> emptyList()
    }
}

private fun TileSetting.ends(name: String): List<OptionEnd> {
    fun end(value: FieldValue, words: String, bounded: Boolean = true): OptionEnd? {
        val json = value.toSettingJson() ?: return null
        return OptionEnd(name, json, ofKnobs = false, words, bounded)
    }
    return when (type) {
        "number" -> {
            val far = max(abs(value?.doubleOrNull ?: 1.0), 1.0) * UNBOUNDED_TIMES
            listOf(min to 0.0, max to far).map { (bound, otherwise) ->
                val number = bound ?: otherwise
                end(FieldValue(number = number), JsonPrimitive(number).content.removeSuffix(".0"), bounded = bound != null)
            }
        }

        "switch" -> listOf(false, true).map { end(FieldValue(on = it), it.toString()) }

        "choice" -> choices.map { end(FieldValue(choice = it), it) }

        "time" -> listOf(end(FieldValue(time = 0), "00:00"), end(FieldValue(time = LAST_MINUTE), "23:59"))

        "date" -> FAR_DATES.map { end(FieldValue(date = it), "in ${it.year}", bounded = false) }

        "text" -> listOf("" to "empty", "W".repeat(TILE_RECORD_TEXT_MAX_CHARS) to "$TILE_RECORD_TEXT_MAX_CHARS characters long")
            .map { (text, words) -> end(FieldValue(text = text), words, bounded = false) }

        else -> emptyList()
    }.filterNotNull()
}
