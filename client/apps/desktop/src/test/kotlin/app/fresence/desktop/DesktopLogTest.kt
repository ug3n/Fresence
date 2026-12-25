package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.LogSession
import app.fresence.ui.feedback.logBody
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val SESSION = LogSession("1.0", "Linux", "Test PC")

class DesktopLogTest {
    private fun logFile(now: () -> kotlin.time.Instant) = LogFile(tempDir("desktop-logs").toFile(), SESSION, now)

    private fun stderrOf(block: () -> Unit): List<String> {
        val stderr = ByteArrayOutputStream()
        val original = System.err
        System.setErr(PrintStream(stderr, true, Charsets.UTF_8))
        try {
            block()
        } finally {
            System.setErr(original)
        }
        return stderr.toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() }
    }

    @Test
    fun aReleaseBuildWritesNoDebugLineAndTheFileNeverDoes() = runBlocking {
        val now = kotlin.time.Instant.parse("2026-10-05T12:00:00Z")
        val file = logFile { now }

        val release = stderrOf { DesktopLogger(LogReports { now }, file, debugLines = false).debug("item_seen") }
        val dev = stderrOf { DesktopLogger(LogReports { now }, file, debugLines = true).debug("item_seen") }

        assertEquals(emptyList(), release)
        assertEquals(listOf("debug item_seen"), dev)
        assertEquals(1, DesktopPlatform(logFile = file).logSharing!!.logs().trim().lines().size)
    }

    @Test
    fun aWithheldFieldIsAbsentFromReleaseStderr() {
        val now = kotlin.time.Instant.parse("2026-10-05T12:00:00Z")
        val file = logFile { now }

        val lines = stderrOf {
            StderrLog(debugLines = false).warn("window_unmatched", "title" to "Secret Song", "kind" to "music")
            DesktopLogger(LogReports { now }, file, debugLines = false).warn("window_unmatched", "title" to "Secret Song", "kind" to "music")
        }

        assertEquals(List(2) { "warn window_unmatched kind=music" }, lines)
    }

    @Test
    fun aCauseLoggedThroughTheProcessLogAndThePlatformReachesTheSink() {
        val log = RecordingLog("desktop")
        val cause = IllegalStateException("boom")
        try {
            ProcessLog.attach(log)
            ProcessLog.warn("forwarded", cause = cause)
        } finally {
            ProcessLog.attach(null)
        }
        DesktopPlatform(log = log).logError("through_platform", cause = cause)

        assertEquals(listOf<Throwable?>(cause), log.causes("forwarded"))
        assertEquals(listOf<Throwable?>(cause), log.causes("through_platform"))
    }

    private fun restoringOutput(block: () -> Unit) {
        val out = System.out
        val err = System.err
        try {
            block()
        } finally {
            System.setOut(out)
            System.setErr(err)
        }
    }

    @Test
    fun aForwardedHelperLineWithAHomePathIsScrubbedWithoutADesktopLog() {
        val home = System.getProperty("user.home")

        val lines = stderrOf {
            restoringOutput {
                captureOutput(null, release = true)
                "helper: cannot open $home/.config/x\nhelper: retrying\n".byteInputStream().bufferedReader().forEachLine(System.err::println)
            }
        }

        assertEquals(listOf("helper: cannot open ~/.config/x", "helper: retrying"), lines)
    }

    @Test
    fun aDesktopLogOverTheLimitAtStartMovesAsideAndTheNewOneStartsEmpty() {
        val log = tempDir("desktop-output").resolve("desktop.log")
        Files.writeString(log, "old line\n".repeat(3))

        restoringOutput {
            captureOutput(log, release = true, rotateAt = 20) { Instant.parse("2026-09-30T18:00:00Z") }
            System.out.println("desktop_started ${System.getProperty("user.home")}/a")
        }

        assertEquals("old line\n".repeat(3), Files.readString(log.resolveSibling("desktop.log.1")))
        assertEquals("2026-09-30T18:00:00Z desktop_started ~/a\n", Files.readString(log))
    }

    @Test
    fun aDesktopLogRotatesWhileRunningKeepingOnePreviousFile() {
        val log = tempDir("desktop-output").resolve("desktop.log")

        restoringOutput {
            captureOutput(log, release = true, rotateAt = 40) { Instant.parse("2026-09-30T18:00:00Z") }
            listOf("first", "second", "third", "fourth", "fifth").forEach(System.err::println)
        }

        fun events(file: java.nio.file.Path) = Files.readAllLines(file).map { it.substringAfter(' ') }
        assertEquals(listOf("third", "fourth"), events(log.resolveSibling("desktop.log.1")))
        assertEquals(listOf("fifth"), events(log))
    }

    @Test
    fun coreEventsAreQuotedKeyValueLines() {
        assertEquals("core_started", logBody("core_started", emptyArray()))
        assertEquals(
            "core_clip_posted media_id=m1 retry_in=3 ok=true error=\"java.io.IOException: gone\" missing=null",
            logBody(
                "core_clip_posted",
                arrayOf("media_id" to "m1", "retry_in" to 3, "ok" to true, "error" to java.io.IOException("gone"), "missing" to null),
                dev = true,
            ),
        )
    }

    @Test
    fun theProcessLogIsStderrOnlyUntilTheDesktopLoggerIsAttached() = runBlocking {
        val now = kotlin.time.Instant.parse("2026-10-05T12:00:00Z")
        val file = logFile { now }
        val stderr = ByteArrayOutputStream()
        val original = System.err
        System.setErr(PrintStream(stderr, true, Charsets.UTF_8))
        try {
            ProcessLog.warn("keyring_session_bus_unavailable", "error" to "no bus")
            ProcessLog.attach(DesktopLogger(LogReports { now }, file, debugLines = false))
            ProcessLog.info("keyring_file_fallback", "path" to "/home/a/state.key", "exit" to 2)
        } finally {
            ProcessLog.attach(null)
            System.setErr(original)
        }

        assertEquals(
            listOf("warn keyring_session_bus_unavailable error=\"no bus\"", "info keyring_file_fallback exit=2"),
            stderr.toString(Charsets.UTF_8).lines().filter { it.isNotEmpty() },
        )
        assertEquals(
            listOf("2026-10-05T12:00:00Z info keyring_file_fallback exit=2"),
            DesktopPlatform(logFile = file).logSharing!!.logs().lines().drop(1).filter { it.isNotEmpty() },
        )
    }

    @Test
    fun aCrashOfABuildWithoutCrashReportsLeavesItsCauseInTheLog() {
        val log = RecordingLog("desktop")
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            logUncaughtExceptions(log)
            Thread { throw IllegalStateException("window gone") }.apply { start() }.join()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }

        val fields = log.fields("desktop_uncaught_exception").single()
        assertEquals("java.lang.IllegalStateException: window gone", log.causes("desktop_uncaught_exception").single().toString())
        assertTrue(fields["at"].toString().startsWith("app.fresence.desktop.DesktopLogTest"), fields["at"].toString())
    }

    @Test
    fun theFeedbackLogCarriesCoreEventsWithoutContent() = runBlocking {
        val now = kotlin.time.Instant.parse("2026-10-05T12:00:00Z")
        val file = logFile { now }
        val log = DesktopLogger(LogReports { now }, file)

        log.info("collect_track_changed", "title" to "Song by Artist", "kind" to "music")
        log.info("desktop_away_changed", "away" to true)
        log.error("core_socket_failed", "error" to "closed", "room_id" to "r1")

        val shared = DesktopPlatform(logFile = file).logSharing!!.logs().lines()
        assertEquals("2026-10-05T12:00:00Z info session version=1.0 os=Linux device=\"Test PC\"", shared.first())
        assertEquals(
            listOf(
                "2026-10-05T12:00:00Z info collect_track_changed kind=music",
                "2026-10-05T12:00:00Z info desktop_away_changed away=true",
                "2026-10-05T12:00:00Z error core_socket_failed error=closed room_id=r1",
            ),
            shared.drop(1).filter { it.isNotEmpty() },
        )
    }
}
