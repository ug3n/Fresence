package app.fresence.demo

import app.fresence.card.scene.sceneOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DemoScenesTest {
    private fun wireOf(case: String) = Json.parseToJsonElement(File("../../../protocol/tests/cases/scene/scene--$case.json").readText())
        .jsonObject.getValue("wire").jsonPrimitive.content

    @Test
    fun theDemoScenesAreTheCasesAndDraw() {
        assertEquals(wireOf("tile-gpu"), GPU_CASE)
        assertEquals(wireOf("tile-commits-grid"), COMMITS_CASE)
        assertNotNull(sceneOf(gpuScene()))
        assertNotNull(sceneOf(commitsScene()))
    }
}
