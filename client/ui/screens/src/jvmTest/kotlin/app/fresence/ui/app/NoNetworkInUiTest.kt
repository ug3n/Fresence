package app.fresence.ui.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class NoNetworkInUiTest {
    @Test
    fun uiGoesToTheNetworkOnlyThroughTheAgent() {
        val sources = inUiModules("src/commonMain/kotlin")
        check(sources.size == uiModules.size) { "run from the ui module, not ${File(".").absolutePath}" }
        val offenders = sources.asSequence().flatMap { it.walk() }
            .filter { it.extension == "kt" }
            .filter { file -> file.readText().let { "io.ktor" in it || "HttpClient(" in it } }
            .map { it.path }
            .toList()
        assertEquals(emptyList(), offenders, "ui code must call the agent instead of opening its own HTTP client")
    }
}
