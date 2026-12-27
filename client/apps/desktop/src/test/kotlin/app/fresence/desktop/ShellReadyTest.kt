package app.fresence.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShellReadyTest {
    private val ready = File(checkNotNull(System.getProperty("fresence.shellModule"))).resolve("ready")
    private val shells = ready.listFiles { file -> file.isDirectory }.orEmpty().toList()

    // The app and the agent read these fields to recognise a shell.
    @Test
    fun everyReadyShellNamesItselfAndStaysInsideItsConfig() {
        assertTrue(shells.isNotEmpty(), "no ready shells in $ready")
        shells.forEach { shell ->
            val described = Json.parseToJsonElement(shell.resolve("shell.json").readText()).jsonObject
            fun text(field: String) = described.getValue(field).jsonPrimitive.also { assertTrue(it.isString) }.content
            listOf("name", "author", "tested").forEach { assertTrue(text(it).isNotBlank(), "$shell: $it") }
            val has = described.getValue("has").jsonArray.map { it.jsonPrimitive.content }
            assertTrue(has.isNotEmpty(), "$shell: has")
            val outside = (has + text("config")).filter { it.isBlank() || File(it).isAbsolute || ".." in it.split("/") }
            assertEquals(emptyList(), outside, "$shell")
            assertTrue(shell.resolve("ready.md").length() > 0, "$shell: ready.md")
            described["find"]?.jsonArray.orEmpty().map { it.jsonObject }.forEach { step ->
                assertTrue("en" in step.getValue("text").jsonObject, "$shell: $step")
                step["picture"]?.let { assertTrue(shell.resolve(it.jsonPrimitive.content).isFile, "$shell: $step") }
            }
        }
    }

    @Test
    fun noReadyFileHoldsAPathOfTheMachineItWasWrittenOn() {
        val private = Regex("""/(home|Users)/\w|/var/tmp/""")
        val leaking = ready.walk().filter { it.isFile && private.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(emptyList(), leaking.toList())
    }
}
