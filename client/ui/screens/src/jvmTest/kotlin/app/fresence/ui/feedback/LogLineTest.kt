package app.fresence.ui.feedback

import kotlinx.serialization.SerializationException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private fun frame(type: String, line: Int) = StackTraceElement(type, "run", "File.kt", line)

private fun <T : Throwable> T.at(vararg frames: StackTraceElement): T = apply { stackTrace = arrayOf(*frames) }

class LogLineTest {
    @Test
    fun aValueNeverBreaksTheLineOrEndsItsQuotingEarly() {
        val line = logBody(
            "event",
            arrayOf("quoted" to "say \"hi\"", "broken" to "a\r\nb", "pair" to "k=v", "empty" to "", "plain" to 3, "path" to "C:\\Users"),
            dev = true,
        )

        assertEquals("""event quoted="say \"hi\"" broken="a\r\nb" pair="k=v" empty="" plain=3 path=C:\\Users""", line)
    }

    @Test
    fun aWrappedFailureShowsBothTypesAndTheirFrames() {
        val root = IOException("disk full").at(frame("java.io.Disk", 7))
        val cause = IllegalStateException("save failed", root).at(frame("app.fresence.Store", 3))

        assertEquals(
            "store_failed cause=\"java.lang.IllegalStateException: save failed\"\n" +
                "\tat app.fresence.Store.run(File.kt:3)\n" +
                "\tCaused by: java.io.IOException: disk full\n" +
                "\tat java.io.Disk.run(File.kt:7)",
            logBody("store_failed", emptyArray(), cause),
        )
    }

    @Test
    fun aDeepStackKeepsTheTopFrameAndTheAppFramesWithinTheBound() {
        val frames = Array(300) { frame(if (it in 200..201) "app.fresence.Deep" else "lib.Recursion", it) }
        val root = IOException("root").at(*frames)

        val lines = logBody("deep", emptyArray(), RuntimeException("top", root).at(*frames)).lines().filter { it.startsWith("\tat ") }

        assertEquals(24, lines.size)
        assertEquals("\tat lib.Recursion.run(File.kt:0)", lines.first())
        assertEquals(4, lines.count { "app.fresence.Deep" in it })
    }

    @Test
    fun aSerializationFailureAnywhereInTheChainLeavesNoMessage() {
        val quoting = SerializationException("Unexpected JSON: {\"title\":\"Secret Song\"}").at(frame("app.fresence.Decoder", 1))
        val wrapper = RuntimeException(quoting).at(frame("app.fresence.Loader", 2))

        val line = logBody("decode_failed", arrayOf("error" to wrapper), wrapper)
        val sentry = logEvent("decode_failed", emptyArray(), wrapper).contexts["log"].toString()

        assertFalse("Secret" in line, line)
        assertFalse("Secret" in sentry, sentry)
        assertTrue("Caused by: kotlinx.serialization.SerializationException" in line, line)
    }

    @Test
    fun aStackStaysWithItsLineThroughExportAndCut() {
        val start = Instant.parse("2026-10-01T00:00:00Z")
        var clock = start
        val logs = LogFile(Files.createTempDirectory("logs").toFile(), TEST_SESSION) { clock }
        val cause = IOException("gone").at(frame("app.fresence.Net", 1), frame("app.fresence.Net", 2))
        val stack = listOf("\tat app.fresence.Net.run(File.kt:1)", "\tat app.fresence.Net.run(File.kt:2)")

        logs.append(LogLevel.WARN, "stale", emptyArray(), cause)
        clock = start + 30.hours
        logs.append(LogLevel.WARN, "recent", emptyArray(), cause)
        logs.append(LogLevel.INFO, "last", emptyArray())
        val shared = ByteArrayOutputStream().also { logs.export(it) }.toString()

        val recent = "2026-10-02T06:00:00Z warn recent cause=\"java.io.IOException: gone\""
        val last = "2026-10-02T06:00:00Z info last"
        val session = shared.substringBefore('\n')
        assertEquals(listOf(session, recent) + stack + last, shared.trimEnd().lines())

        val head = "$session\n$recent\n${stack.joinToString("\n")}\n"
        val room = 400_000 - session.length - 1
        val cut = feedbackLog(head + "$last\n".repeat(room / (last.length + 1) - 1)).bytes!!.decodeToString()
        val tail = feedbackLog(head + "x".repeat(room - stack[1].length - 2)).bytes!!.decodeToString()
        assertTrue(cut.startsWith("$session\n$last"), cut.take(200))
        assertTrue(tail.startsWith("$session\nx"), tail.take(200))
    }

    @Test
    fun aPathUrlAndEmailInAnExceptionMessageAreScrubbedInEveryReleaseSink() {
        val home = System.getProperty("user.home")
        val cause = IOException("$home/Pictures/cat.jpg: GET https://bob:pw@api.example.org:8443/v1/me?token=t0p failed for bob@example.org")
        val logs = LogFile(Files.createTempDirectory("logs").toFile(), TEST_SESSION) { Instant.parse("2026-10-01T00:00:00Z") }
        logs.append(LogLevel.WARN, "io_failed", arrayOf("error" to cause), IllegalStateException("save", cause))
        val file = ByteArrayOutputStream().also { logs.export(it) }.toString()
        val logcat = logBody("io_failed", arrayOf("error" to cause), IllegalStateException("save", cause))
        val stderr = levelledLine(LogLevel.WARN, "io_failed", arrayOf("error" to cause), cause)

        for (sink in listOf(file, logcat, stderr)) {
            assertTrue("~/Pictures/cat.jpg: GET api.example.org failed for <email>" in sink, sink)
            assertFalse(home in sink || "token" in sink || "bob" in sink.substringBefore("\n\tat "), sink)
        }
    }

    @Test
    fun aLineBelowWarnNamesItsCauseWithoutFrames() {
        val cause = IllegalStateException("save", IOException("gone").at(frame("app.fresence.Net", 1)))

        assertEquals(
            "info io_failed cause=\"java.lang.IllegalStateException: save; caused by java.io.IOException: gone\"",
            levelledLine(LogLevel.INFO, "io_failed", emptyArray(), cause),
        )
        assertTrue("\n\tat app.fresence.Net.run(File.kt:1)" in levelledLine(LogLevel.WARN, "io_failed", emptyArray(), cause))
    }

    @Test
    fun aWrappedFailureBelowWarnStillNamesItsRootCause() {
        val root = IOException("GET https://api.example.org/v1/me?token=t0p refused").at(frame("app.fresence.Net", 1))
        val cause = IllegalStateException("save failed", RuntimeException("middle", root))

        assertEquals(
            "info io_failed cause=\"java.lang.IllegalStateException: save failed; caused by java.io.IOException: GET api.example.org refused\"",
            levelledLine(LogLevel.INFO, "io_failed", emptyArray(), cause),
        )
    }

    @Test
    fun aWithheldFieldIsAbsentFromTheReleaseSinks() {
        val fields = arrayOf<Pair<String, Any?>>("title" to "Secret Song", "kind" to "music")

        assertEquals("track kind=music", logBody("track", fields))
        assertEquals("info track kind=music", levelledLine(LogLevel.INFO, "track", fields))
        assertEquals("""track title="Secret Song" kind=music""", logBody("track", fields, dev = true))
    }

    @Test
    fun aHomePathWithDoubledBackslashesIsScrubbed() {
        val home = """C:\Users\Bob Smith"""

        assertEquals("""~\\Music\\a.mp3""", scrub("""C:\\Users\\Bob Smith\\Music\\a.mp3""", home))
        assertEquals("""{"path":"~\\a"}""", scrub("""{"path":"c:\\users\\bob smith\\a"}""", home))
        assertEquals("""open ~\a and ~/b""", scrub("""open C:\Users\Bob Smith\a and C:/Users/Bob Smith/b""", home))
        assertEquals("""C:\Users\Bob Smithers""", scrub("""C:\Users\Bob Smithers""", home))
    }

    @Test
    fun aPathCutByTheTextLimitLeavesNoPartOfTheHome() {
        val home = System.getProperty("user.home")

        val line = logBody("io_failed", emptyArray(), IOException("x".repeat(170) + " $home/cat.jpg"))

        assertFalse(home.take(5) in line.substringBefore("\n\tat "), line)
    }
}
