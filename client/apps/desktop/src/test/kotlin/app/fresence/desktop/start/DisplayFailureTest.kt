package app.fresence.desktop.start

import app.fresence.desktop.os.DisplayProblem
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class DisplayFailureTest {
    private val dir: File = Files.createTempDirectory("fresence-failure").toFile()
    private val log = LogFile(dir, LogSession("dev", "linux", "pc")) { Instant.fromEpochMilliseconds(0) }
    private val printed = ByteArrayOutputStream()
    private val stderr = PrintStream(printed, true, Charsets.UTF_8)
    private val problem = DisplayProblem("There is no X display.", IllegalStateException("no server"))

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun theLineIsPrintedBeforeTheNotificationIsTried() {
        var seenByNotify = ""
        val notices = mutableListOf<Pair<String, String>>()

        reportDisplayProblem(problem, log, stderr, 1.minutes) { summary, body ->
            seenByNotify = printed.toString(Charsets.UTF_8)
            notices += summary to body
        }

        assertEquals("Fresence cannot start. There is no X display.\n", seenByNotify)
        assertEquals(listOf("Fresence cannot start" to "There is no X display."), notices)
        assertContains(logged(), "desktop_display_unavailable")
    }

    @Test
    fun aBrokenBusLeavesTheLineAndIsLogged() {
        reportDisplayProblem(problem, log, stderr, 1.minutes) { _, _ -> error("no bus") }

        assertEquals("Fresence cannot start. There is no X display.\n", printed.toString(Charsets.UTF_8))
        assertContains(logged(), "desktop_display_notice_failed")
    }

    @Test
    fun aSilentBusDoesNotKeepTheAppWaiting() {
        val never = CountDownLatch(1)

        reportDisplayProblem(problem, log, stderr, Duration.ZERO) { _, _ -> never.await() }

        assertContains(logged(), "desktop_display_notice_failed")
        never.countDown()
    }

    private fun logged(): String = dir.resolve("fresence.log").readText()
}
