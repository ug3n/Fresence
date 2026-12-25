package app.fresence.desktop

import app.fresence.card.tile.WidgetKind
import app.fresence.desktop.api.apiName
import app.fresence.desktop.api.apiType
import app.fresence.model.FlightPhase
import app.fresence.model.computerElements
import app.fresence.protocol.ApiLoop
import app.fresence.protocol.ApiResult
import app.fresence.protocol.ApiScene
import fresence.content.v1.ChessMode
import fresence.content.v1.MediaKind
import fresence.content.v1.WeatherCondition
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShellSamplesTest {
    private val samples = File(checkNotNull(System.getProperty("fresence.shellModule")), "samples")
    private val files = samples.listFiles { file -> file.extension == "json" }.orEmpty()
    private val strict = Json { explicitNulls = false }

    // "status" is of the module, not of the API: a lost connection is not something a reply says.
    private fun reply(file: File) = JsonObject(strict.parseToJsonElement(file.readText()).jsonObject - "status")

    private fun tiles() = files.flatMap { strict.decodeFromJsonElement(ApiResult.serializer(), reply(it)).rooms.orEmpty() }
        .flatMap { it.people }
        .flatMap { it.tiles }

    @Test
    fun everySampleSurvivesTheTypesOfTheLocalApi() {
        assertTrue(files.isNotEmpty(), "no samples in $samples")
        files.forEach { assertSurvives(ApiResult.serializer(), reply(it), it.name) }
        tiles().forEach { tile -> tile.scene?.let { assertSurvives(ApiScene.serializer(), it, "scene ${tile.id}") } }
    }

    @Test
    fun everyTypeOfTileHasASample() {
        assertEquals(emptyList(), WidgetKind.entries.map { it.apiType } - tiles().map { it.type }.toSet())
    }

    @Test
    fun everyValueWithAFixedSetIsOneTheAppSends() {
        val tiles = tiles()
        val items = tiles.flatMap { it.items.orEmpty() }
        assertSent(WidgetKind.entries.map { it.apiType }, tiles.map { it.type } + items.mapNotNull { it.type }, "type")
        assertSent(WeatherCondition.entries.map { it.apiName }, tiles.mapNotNull { it.condition }, "condition")
        assertSent(FlightPhase.entries.map { it.apiName }, tiles.mapNotNull { it.phase }, "phase")
        assertSent(MediaKind.entries.mapNotNull { it.apiName }, tiles.mapNotNull { it.kind }, "kind")
        assertSent(ChessMode.entries.map { it.apiName }, tiles.mapNotNull { it.mode }, "mode")
        assertSent(computerElements + "battery", items.mapNotNull { it.source }, "source of an item")
        tiles.mapNotNull { it.scene }.flatMap(::loops).forEach { assertSurvives(ApiLoop.serializer(), it, "loop") }
    }

    @Test
    fun everyPostOfTheSamplesHasItsFile() {
        val named = tiles().flatMap { it.items.orEmpty() }.mapNotNull { it.path }
        assertTrue(named.isNotEmpty(), "no post with a file in $samples")
        assertEquals(emptyList(), named.filterNot { samples.resolve(it).isFile })
    }

    private fun assertSent(sent: List<String>, sampled: List<String>, field: String) = assertEquals(emptyList(), sampled.distinct() - sent.toSet(), field)

    private fun loops(element: JsonElement): List<JsonElement> = when (element) {
        is JsonObject -> listOfNotNull(element["loop"]) + element.values.flatMap(::loops)
        is JsonArray -> element.flatMap(::loops)
        else -> emptyList()
    }

    private fun <T> assertSurvives(serializer: KSerializer<T>, sample: JsonElement, name: String) {
        val encoded = strict.encodeToJsonElement(serializer, strict.decodeFromJsonElement(serializer, sample))
        assertEquals(sample, encoded, name)
    }
}
