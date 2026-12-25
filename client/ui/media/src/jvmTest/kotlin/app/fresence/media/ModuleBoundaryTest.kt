package app.fresence.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class ModuleBoundaryTest {
    private val forbidden = Regex("^import app\\.fresence\\.(model|protocol|thumbhash)\\b")

    @Test
    fun noSourceOfTheModuleImportsTheModelProtocolOrThumbhash() {
        val offenders = File("src").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> file.readLines().withIndex().filter { forbidden.containsMatchIn(it.value) }.map { "${file.path}:${it.index + 1}: ${it.value}" } }
            .toList()
        assertTrue(offenders.isEmpty(), "client/ui/media must not reach the card model, protocol or thumbhash: $offenders")
    }

    @Test
    fun theScanSeesTheModulesSources() {
        assertTrue(File("src/commonMain").walkTopDown().any { it.extension == "kt" }, "the working directory of the test is not the module")
    }
}
