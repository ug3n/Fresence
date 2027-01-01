package app.fresence.client.tiles

import fresence.content.v1.Scene
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RECORD_PROPERTY = "fresence.recordDemoTiles"
private const val GENERATED = "../../engine/demo/src/commonMain/kotlin/app/fresence/demo/SampleTileScenes.kt"
private const val SHIPPED_MAX_BYTES = 100 * 1024
private const val LITERAL_CHARS = 512
private val programs = TileGuide.examples

private val requests = mapOf(
    "coffee" to "how many coffees I had today, I tap after each one. too many should look alarming",
    "review" to "how many pull requests wait for my review",
    "gpu" to "GPU load as a lava lamp, turns red when it runs hot",
    "water" to "how much water I drank today, I tap after each glass. the tile fills up",
    "trip" to "days until Lisbonne, the sign grows as the flight gets closer",
)
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val drawnAt = Instant.parse("2026-11-08T12:00:00Z").toEpochMilli()

class DemoTileScenesTest {
    @Test
    fun theDemoShipsTheScenesTheExamplesDrawNow() = runTest {
        val written = File(GENERATED)
        val drawn = generated()
        if (System.getProperty(RECORD_PROPERTY).toBoolean()) written.writeText(drawn)

        assertTrue(drawn.length < SHIPPED_MAX_BYTES, "the web demo ships ${drawn.length} bytes of scenes")
        assertTrue(
            written.takeIf(File::exists)?.readText() == drawn,
            "record it with tools/build/gradle :core:test --tests '*DemoTileScenesTest' -P$RECORD_PROPERTY and commit $GENERATED",
        )
    }

    private suspend fun generated(): String {
        val declared = StringBuilder()
        val scenes = StringBuilder()
        for (key in programs) {
            val code = checkNotNull(TileGuide.example(key, newApi = false))
            val runner = TileRunner(key, code, TileGuide.exampleSource(key, newApi = false))
            val program = runner.describe(drawnAt).value()
            val states = runner.states(drawnAt).value()
            val knobs = program.knobs.mapValues { it.value.jsonObject }
            declared.appendLine("    SampleProgram(")
            declared.appendLine("        key = ${key.literal()},")
            declared.appendLine("        name = ${program.name.literal()},")
            declared.appendLine("        request = ${requests.getValue(key).literal()},")
            declared.appendLine("        shell = ${program.shell?.literal()},")
            declared.appendLine("        knobs = listOf(")
            knobs.forEach { (id, spec) -> declared.appendLine("            ${knob(id, spec)},") }
            declared.appendLine("        ),")
            declared.appendLine("        moves = ${program.moves},")
            declared.appendLine("        states = listOf(${states.keys.joinToString { it.literal() }}),")
            declared.appendLine("    ),")

            suspend fun draw(cols: Int, rows: Int, state: String?, turned: Pair<String, JsonElement>?) {
                val input = TileInput(cols, rows, drawnAt, state?.let(states::getValue), JsonObject(listOfNotNull(turned).toMap()))
                val wire = Scene.ADAPTER.encodeByteString(runner.render(input).value()).base64()
                val knob = turned?.let { "${it.first.literal()} to ${value(it.second as JsonPrimitive)}" }
                scenes.appendLine(
                    "    SampleScene(${key.literal()}, $cols, $rows, ${state?.literal()}, $knob, ${wire.chunked(LITERAL_CHARS).joinToString(" +\n") {
                        it.literal()
                    }}),",
                )
            }

            for ((cols, rows) in sizes) {
                for (state in listOf(null) + states.keys) draw(cols, rows, state, null)
                if (cols == 2 && rows == 2) for ((id, spec) in knobs) draw(cols, rows, null, id to other(spec))
            }
        }
        return buildString {
            appendLine("@file:Suppress(\"ktlint\")")
            appendLine()
            appendLine("package app.fresence.demo")
            appendLine()
            appendLine("import app.fresence.model.scene.KnobValue")
            appendLine("import app.fresence.model.scene.TileKnob")
            appendLine()
            appendLine("internal val SAMPLE_PROGRAMS = listOf(")
            append(declared)
            appendLine(")")
            appendLine()
            appendLine("internal val SAMPLE_SCENES = listOf(")
            append(scenes)
            appendLine(")")
        }
    }

    private fun knob(id: String, spec: JsonObject): String {
        fun primitive(name: String) = spec[name] as? JsonPrimitive
        val label = checkNotNull(primitive("label")).content.literal()
        val value = checkNotNull(primitive("value"))
        val options = spec["choice"] as? JsonArray
        return when {
            options != null -> "TileKnob.Choice(${id.literal()}, $label, ${value.content.literal()}, " +
                "listOf(${options.joinToString { (it as JsonPrimitive).content.literal() }}))"
            value.content.toBooleanStrictOrNull() != null -> "TileKnob.Switch(${id.literal()}, $label, ${value.content})"
            else -> "TileKnob.Slider(${id.literal()}, $label, ${value.doubleOrNull}, ${primitive("min")?.doubleOrNull}, " +
                "${primitive("max")?.doubleOrNull}, ${primitive("step")?.doubleOrNull ?: 1.0}, " +
                "${primitive("unit")?.content.orEmpty().literal()})"
        }
    }

    private fun other(spec: JsonObject): JsonPrimitive {
        val value = checkNotNull(spec["value"] as? JsonPrimitive)
        val options = spec["choice"] as? JsonArray
        if (options != null) return options[(options.indexOf(value) + 1) % options.size] as JsonPrimitive
        value.content.toBooleanStrictOrNull()?.let { return JsonPrimitive(!it) }
        val max = checkNotNull((spec["max"] as? JsonPrimitive)?.doubleOrNull)
        val min = checkNotNull((spec["min"] as? JsonPrimitive)?.doubleOrNull)
        return JsonPrimitive(if (value.doubleOrNull == max) min else max)
    }

    private fun value(value: JsonPrimitive) = when {
        value.isString -> "KnobValue.Word(${value.content.literal()})"
        value.content.toBooleanStrictOrNull() != null -> "KnobValue.Flag(${value.content})"
        else -> "KnobValue.Amount(${value.doubleOrNull})"
    }

    private fun String.literal() = "\"" + replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

    private fun <T> TileResult<T>.value(): T {
        assertEquals(null, (this as? TileResult.Failed)?.problem)
        return (this as TileResult.Ok<T>).value
    }
}
