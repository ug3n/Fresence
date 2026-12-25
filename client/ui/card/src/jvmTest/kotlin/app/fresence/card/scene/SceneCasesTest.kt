package app.fresence.card.scene

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeBase64
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.Scene as WireScene

class SceneCasesTest {
    private val dir = File("../../../protocol/tests/cases/scene")

    @Test
    fun everyCaseReadsAsItExpects() {
        val files = dir.listFiles { file -> file.extension == "json" }.orEmpty().sorted()
        assertTrue(files.size >= 14, "cases in ${dir.absolutePath}: ${files.size}")
        val failures = files.mapNotNull { file ->
            runCatching { run(Json.parseToJsonElement(file.readText()).jsonObject) }.exceptionOrNull()?.let { "${file.name}: ${it.message}" }
        }
        assertEquals(emptyList(), failures)
    }

    private fun run(case: JsonObject) {
        val expect = case.getValue("expect").jsonObject
        val scene = sceneOf(WireScene.ADAPTER.decode(bytes(case)))
        assertEquals(expect.getValue("drawn").jsonPrimitive.boolean, scene != null, "drawn")
        if (scene == null) return
        val nodes = scene.nodes.flatMap { it.withDescendants() }
        assertEquals(expect.getValue("nodes").jsonArray.map { it.jsonPrimitive.content }, nodes.map { it.id }, "nodes")
        expect["nums"]?.jsonObject?.forEach { (id, keys) ->
            assertEquals(keys.jsonArray.map { it.jsonPrimitive.content }, nodes.single { it.id == id }.nums.keys.sorted(), "nums of $id")
        }
    }

    private fun bytes(case: JsonObject): ByteArray {
        val pad = case["pad"]?.jsonObject
        var bytes = decoded(case)
        if (pad != null) repeat(pad.getValue("count").jsonPrimitive.int) { bytes += decoded(pad) }
        return bytes
    }

    private fun decoded(of: JsonObject): ByteArray = of.getValue("wire").jsonPrimitive.content.decodeBase64()!!.toByteArray()

    private fun SceneNode.withDescendants(): List<SceneNode> = listOf(this) + children.flatMap { it.withDescendants() } + clip?.withDescendants().orEmpty()
}
