package app.fresence.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JnaLicenceTest {
    private val libraries: List<JsonObject> by lazy {
        val json = checkNotNull(javaClass.getResourceAsStream("/aboutlibraries.json")).bufferedReader().use { it.readText() }
        Json.parseToJsonElement(json).jsonObject.getValue("libraries").jsonArray.map { it.jsonObject }
    }

    private val jna get() = libraries.single { it.getValue("uniqueId").jsonPrimitive.content == "net.java.dev.jna:jna" }

    @Test
    fun theLicencesScreenShowsOnlyTheChosenLicenceOfJna() {
        assertEquals(listOf("Apache-2.0"), jna.getValue("licenses").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun theLicencesScreenShowsTheJnaVersionOfTheCatalog() {
        assertEquals(System.getProperty("fresence.jnaVersion"), jna.getValue("artifactVersion").jsonPrimitive.content)
    }

    @Test
    fun noTwoArtifactsOfOneGroupShareAnEntryNameOnTheLicencesScreen() {
        val repeated = libraries
            .groupBy { it.getValue("uniqueId").jsonPrimitive.content.substringBefore(":") to it.getValue("name").jsonPrimitive.content }
            .filterValues { it.size > 1 }
            .keys
        assertTrue(repeated.isEmpty(), "entries of one group sharing a name: $repeated")
    }
}
