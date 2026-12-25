package app.fresence.ui.settings

import com.mikepenz.aboutlibraries.Libs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.FileSystems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LicensesTest {
    private val appDir = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "release/licenses/libraries").isDirectory }
    private val records = File(appDir, "release/licenses/libraries").listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }
    private val parsed = records.associateWith { Json.parseToJsonElement(it.readText()).jsonObject }

    @Test
    fun theLicensesScreenRendersEveryRecordWithItsFilesGlobs() {
        val licenses = File(appDir, "release/licenses/licenses").listFiles().orEmpty().map { Json.parseToJsonElement(it.readText()).jsonObject }
        val aggregate = JsonObject(
            mapOf(
                "libraries" to JsonArray(parsed.values.toList()),
                "licenses" to JsonObject(licenses.associateBy { it.getValue("hash").jsonPrimitive.content }),
            ),
        )

        val libs = Libs.Builder().withJson(aggregate.toString()).build()

        assertEquals(parsed.size, libs.libraries.size)
    }

    @Test
    fun theScreenListsOpenMlsAndJnaAndEveryMplComponentNamesItsSourceUrl() {
        val aggregate = JsonObject(mapOf("libraries" to JsonArray(parsed.values.toList()), "licenses" to JsonObject(emptyMap())))
        val libs = Libs.Builder().withJson(aggregate.toString()).build()
        val names = libs.libraries.map { it.name }
        assertTrue("OpenMLS" in names || names.any { it.startsWith("openmls") }, "no OpenMLS record")
        assertTrue("JNA" in names, "no JNA record")
        val mpl = parsed.filter { (_, d) -> d["licenses"]?.jsonArray.orEmpty().any { it.jsonPrimitive.content == "MPL-2.0" } }
        assertTrue(mpl.isNotEmpty())
        for ((record, data) in mpl) {
            val url = data["scm"]?.jsonObject?.get("url")?.jsonPrimitive?.content.orEmpty()
            assertTrue(url.startsWith("https://static.crates.io/crates/") && url.endsWith(".crate"), "${record.name}: source URL $url")
        }
    }

    @Test
    fun everyFilesGlobMatchesAFileOfTheTree() {
        val root = appDir.parentFile
        val tracked = appDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        for ((record, data) in parsed) {
            for (glob in data["files"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }) {
                val matcher = FileSystems.getDefault().getPathMatcher("glob:$glob")
                assertTrue(tracked.any { matcher.matches(java.nio.file.Path.of(it)) }, "${record.name}: $glob matches no file")
            }
        }
    }
}
