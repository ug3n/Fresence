package app.fresence.ui.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ShellClockGuardTest {
    private val shellCall = Regex("""\bShell\(""")

    @Test
    fun aTestShellOnTheWallClockDoesNotSnowInsideAComparedFrameInDecember() {
        val uiTests = File("src/jvmTest/kotlin")
        val desktopTests = listOf("src/snapshot", "src/test").map { File("../../apps/desktop/$it") }
        check(uiTests.exists() && desktopTests.all { it.exists() }) { "run from the ui module, not ${File(".").absolutePath}" }
        val bare = uiTests.kotlinFiles().filter { it.name != "TestShell.kt" }.flatMap { it.shellCalls { true } }
        val unpinned = desktopTests.flatMap { it.kotlinFiles() }.flatMap { file -> file.shellCalls { "clock =" !in it } }
        assertEquals(emptyList(), bare, "a jvmTest renders TestShell, which defaults to the demo clock out of the New Year season")
        assertEquals(emptyList(), unpinned, "a desktop test passes its own clock to Shell instead of the system clock")
    }

    private fun File.kotlinFiles() = walk().filter { it.extension == "kt" }.toList()

    private fun File.shellCalls(offending: (String) -> Boolean) =
        readLines().withIndex().filter { shellCall.containsMatchIn(it.value) && offending(it.value) }.map { "$name:${it.index + 1}" }
}
