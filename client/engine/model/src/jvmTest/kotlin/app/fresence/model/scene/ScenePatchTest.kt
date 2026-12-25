package app.fresence.model.scene

import app.fresence.model.brokenBound
import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePatch
import fresence.content.v1.Tap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private fun node(id: String, y: Int = 0, tap: Tap? = null) = SceneNode(id = id, y = Num(value_ = y.toFloat()), tap = tap)

private fun Random.tap(): Tap? = listOf(null, Tap(act = "cup"), Tap(act = "pick", number = nextInt(3).toDouble(), friends = true)).random(this)

private fun Random.nodes() = ('a'..'l').filter { nextInt(3) > 0 }.shuffled(this).map { node(it.toString(), nextInt(2), tap()) }

private fun Random.scene(): Scene = Scene(
    version = 1,
    width = 152f,
    height = 72f,
    plate = listOf("surface", "primary", "").random(this),
    nodes = nodes(),
    tap = tap(),
    back = if (nextBoolean()) null else SceneBack(plate = "surface", nodes = nodes()),
)

private fun cases(): List<File> = generateSequence(File("").absoluteFile) { it.parentFile }
    .map { File(it, "protocol/tests/cases/scene-patch") }
    .first { it.isDirectory }
    .listFiles { file -> file.extension == "json" }
    .orEmpty()
    .sorted()

private fun JsonObject.bytes(name: String): ByteArray = Base64.getDecoder().decode(getValue(name).jsonPrimitive.content)

class ScenePatchTest {
    @Test
    fun aPatchTurnsTheFullDrawingIntoTheNextOne() {
        val random = Random(17)
        repeat(2000) {
            val full = random.scene()
            val next = random.scene()
            val patch = assertNotNull(sceneDiff(full, next))
            assertEquals(next, scenePatched(full, patch), "from $full by $patch")
        }
    }

    @Test
    fun aPatchCarriesOnlyWhatChanged() {
        val full = Scene(nodes = listOf(node("a"), node("b"), node("c"), node("d")))
        val moved = sceneDiff(full, full.copy(nodes = listOf(node("d"), node("a"), node("b"), node("c"))))
        assertEquals(listOf("d"), moved?.nodes?.map { it.node?.id })
        assertEquals(ScenePatch(), sceneDiff(full, full))
    }

    @Test
    fun aSceneThatCannotBeNamedOrIsResizedHasNoPatch() {
        val full = Scene(width = 152f, nodes = listOf(node("a")))
        assertNull(sceneDiff(full, full.copy(width = 312f)))
        assertNull(sceneDiff(full, full.copy(nodes = listOf(node("a"), node("a", 1)))))
        assertNull(sceneDiff(full, full.copy(nodes = listOf(node("")))))
    }

    @Test
    fun theSharedCasesReadAsTheySay() {
        val files = cases()
        assertEquals(5, files.size)
        for (file in files) {
            val case = Json.parseToJsonElement(file.readText()).jsonObject
            val wire = case.getValue("wire").jsonObject
            val expect = case.getValue("expect").jsonObject
            val shown = SceneDrawing.ADAPTER.decode(wire.bytes("full")).patchedBy(ScenePatch.ADAPTER.decode(wire.bytes("patch")))
            val scene = assertNotNull(shown.scene, file.name)
            assertEquals(expect.getValue("nodes").jsonArray.map { it.jsonPrimitive.content }, scene.nodes.map { it.id }, file.name)
            assertEquals(expect.getValue("plate").jsonPrimitive.content, scene.plate, file.name)
            assertEquals(expect["breaks"]?.jsonPrimitive?.content, scene.brokenBound()?.name?.lowercase(), file.name)
        }
    }
}
