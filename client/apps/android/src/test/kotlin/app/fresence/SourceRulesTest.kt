package app.fresence

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val mainSources = File("src/main/kotlin/app/fresence")

private fun offenders(dir: String, rule: Regex): List<String> {
    val files = File(mainSources, dir).walk().filter { it.extension == "kt" }.toList()
    assertTrue(files.isNotEmpty(), "no sources under ${File(mainSources, dir).absolutePath}")
    return files.flatMap { file ->
        file.readLines().withIndex().filter { rule.containsMatchIn(it.value) }.map { "${file.path}:${it.index + 1}" }
    }
}

private fun setContentBodies(source: String): List<String> = Regex("""setContent\s*\{""").findAll(source).map { match ->
    var depth = 1
    var end = match.range.last + 1
    while (depth > 0 && end < source.length) {
        when (source[end]) {
            '{' -> depth++
            '}' -> depth--
        }
        end++
    }
    source.substring(match.range.last + 1, end)
}.toList()

class SourceRulesTest {
    @Test
    fun serviceCoroutinesGoThroughTheLoggingScope() {
        assertEquals(
            emptyList(),
            offenders("service", Regex("""lifecycleScope\s*\.\s*(launch|async)""")),
            "launch through tasks, whose handler logs a failure instead of crashing the process",
        )
    }

    @Test
    fun activityResultsAreRegisteredInOnCreate() {
        assertEquals(
            emptyList(),
            offenders("", Regex("""ActivityResultRegistry""")),
            "a launcher registered on demand loses its result when the activity is recreated; use ResultLauncher",
        )
    }

    @Test
    fun outgoingFilesGetUniqueNames() {
        assertEquals(
            emptyList(),
            offenders("", Regex(""""outgoing/""")),
            "use newOutgoingFile so parallel shares and captures do not overwrite each other",
        )
    }

    @Test
    fun theGestureExclusionModifierRegistersWithTheSystem() {
        val android = File("../../ui/screens/src/androidMain/kotlin/app/fresence/ui/input/GestureExclusion.android.kt").readText()
        assertTrue("systemGestureExclusion {" in android)
    }

    @Test
    fun firstCompositionDoesNotReadAppStateBuiltAfterItsSnapshot() {
        val waits = File(mainSources, "").walk().filter { it.extension == "kt" }.flatMap { file ->
            setContentBodies(file.readText()).filter { "app.running" in it }.map { file.path }
        }.toList()
        assertEquals(
            emptyList(),
            waits,
            "app.running waits for the core built on the io dispatcher; read it before setContent, not inside the composition",
        )
    }

    @Test
    fun releaseCodeDoesNotImportTheDemoModule() {
        assertEquals(
            emptyList(),
            offenders("", Regex("""^import app\.fresence\.demo\.""")),
            "the demo module is a debug-only dependency; put demo code in src/debug",
        )
    }
}
