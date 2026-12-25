package app.fresence.ui.feedback

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal val TEST_SESSION = LogSession("1.0", "Android 15", "Google Pixel 8")
private const val SESSION = """info session version=1.0 os="Android 15" device="Google Pixel 8""""

class LogFileTest {
    private var clock = Instant.parse("2026-10-01T00:00:00Z")
    private val dir = Files.createTempDirectory("logs").toFile()
    private val logs = LogFile(dir, TEST_SESSION) { clock }

    private fun at(after: Duration, event: String, vararg fields: Pair<String, Any?>) {
        clock = Instant.parse("2026-10-01T00:00:00Z") + after
        logs.append(LogLevel.INFO, event, fields)
    }

    private fun exported(): List<String> = ByteArrayOutputStream().also { logs.export(it) }.toString().lines().filter { it.isNotEmpty() }

    private fun shared(): List<String> = exported().drop(1)

    @Test
    fun anExportOfADayOldSessionStartsWithTheSessionLineOnce() {
        at(0.hours, "core_started")
        clock += 23.hours

        assertEquals(listOf("2026-10-01T23:00:00Z $SESSION", "2026-10-01T00:00:00Z info core_started"), exported())
        clock += 25.hours
        assertEquals(listOf("2026-10-03T00:00:00Z $SESSION"), exported())
    }

    @Test
    fun eachLogFileStartsWithTheSessionLine() {
        at(0.hours, "first")
        at(25.hours, "second")
        exported()

        assertEquals("2026-10-01T00:00:00Z $SESSION", File(dir, "fresence.log.1").readLines().first())
        assertEquals("2026-10-02T01:00:00Z $SESSION", File(dir, "fresence.log").readLines().first())
    }

    @Test
    fun theSharedLogKeepsTheLastDayWithoutContent() {
        at(0.hours, "core_started")
        at(20.hours, "collect_track_changed", "title" to "Song by Artist", "kind" to "music")
        at(30.hours, "core_sender_key_rotated", "key_no" to 3)

        assertEquals(
            listOf(
                "2026-10-01T20:00:00Z info collect_track_changed kind=music",
                "2026-10-02T06:00:00Z info core_sender_key_rotated key_no=3",
            ),
            shared(),
        )
    }

    @Test
    fun aValueWithSpacesStaysOneField() {
        at(0.hours, "core_socket_failed", "error" to "socket closed\nby \"peer\"", "held" to listOf(1, 2))

        assertEquals(listOf("""2026-10-01T00:00:00Z info core_socket_failed error="socket closed\nby \"peer\"" held="[1, 2]""""), shared())
    }

    @Test
    fun theFileKeepsAnIdWholeAndTheExportCutsItExceptATraceId() {
        val id = "0123456789abcdef0123456789abcdef"
        val trace = "fedcba9876543210fedcba9876543210"

        at(0.hours, "rpc_failed", "room_id" to id, "trace_id" to trace)

        assertEquals(listOf("2026-10-01T00:00:00Z info rpc_failed room_id=01234567 trace_id=$trace"), shared())
        assertEquals("2026-10-01T00:00:00Z info rpc_failed room_id=$id trace_id=$trace", File(dir, "fresence.log").readLines().last())
    }

    @Test
    fun theExportKeepsANanosecondCountWholeAndCutsAnId() {
        at(0.hours, "first", "recorded_nanos" to 1_234_567_890_123_456_789L, "room_id" to "0123456789abcdef0123456789abcdef")
        at(0.hours, "second", "recorded_nanos" to "0123456789abcdef0123456789abcdef")

        assertEquals(
            listOf(
                "2026-10-01T00:00:00Z info first recorded_nanos=1234567890123456789 room_id=01234567",
                "2026-10-01T00:00:00Z info second recorded_nanos=01234567",
            ),
            shared(),
        )
    }

    @Test
    fun aFloodOfOneEventIsCutToTheBurstAndCounted() {
        repeat(RATE_BURST + 70) { at(0.hours, "rpc_unreachable") }
        at(0.hours, "other")
        repeat(RATE_BURST + 1) { logs.append(LogLevel.WARN, "rpc_unreachable", emptyArray()) }
        at(1.hours, "rpc_unreachable")

        val events = shared().map { it.substringAfter(' ') }

        assertEquals(RATE_BURST + 1, events.count { it == "info rpc_unreachable" })
        assertEquals(RATE_BURST, events.count { it == "warn rpc_unreachable" })
        assertEquals(1, events.count { it == "info other" })
        assertEquals(
            setOf(
                "info log_suppressed suppressed_event=rpc_unreachable suppressed=70",
                "warn log_suppressed suppressed_event=rpc_unreachable suppressed=1",
            ),
            events.filter { "log_suppressed" in it }.toSet(),
        )
        assertEquals("info rpc_unreachable", events.last())
    }

    @Test
    fun anExportTellsWhatIsSuppressedSoFarOnce() {
        repeat(RATE_BURST + 2) { at(0.hours, "outbox_paused") }

        assertEquals("info log_suppressed suppressed_event=outbox_paused suppressed=2", shared().last().substringAfter(' '))
        assertEquals(1, shared().count { "log_suppressed" in it })
        at(0.hours, "outbox_paused")
        assertEquals("info log_suppressed suppressed_event=outbox_paused suppressed=1", shared().last().substringAfter(' '))
    }

    @Test
    fun anErrorLineIsNeverSuppressed() {
        repeat(RATE_BURST * 3) { logs.append(LogLevel.ERROR, "store_decrypt_failed", emptyArray()) }

        assertEquals(RATE_BURST * 3, shared().size)
    }

    @Test
    fun aDayAfterARotationIsStillShared() {
        at(0.hours, "first")
        at(25.hours, "second")
        at(49.hours, "third")
        at(60.hours, "fourth")

        assertEquals(listOf("third", "fourth"), shared().map { it.split(' ')[2] })
    }
}
