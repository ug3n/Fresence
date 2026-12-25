package app.fresence.ui.room

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class SeenMediaFileTest {
    private val dir = Files.createTempDirectory("seen-media")
    private val path = dir.resolve("seen_media.json")
    private val expiry = Instant.parse("2026-10-12T10:00:00Z")
    private val unreadable = mutableListOf<Throwable>()
    private val unwritable = mutableListOf<Throwable>()

    private fun seen(file: Path = path) = SeenMediaFile(file, { unreadable += it }, { unwritable += it })

    @Test
    fun expiriesSurviveARestart() = runBlocking {
        seen().update { it + ("clip" to expiry) }

        assertEquals(mapOf("clip" to expiry), seen().expiries.value)
        assertTrue(unreadable.isEmpty() && unwritable.isEmpty())
    }

    @Test
    fun aDateThatDoesNotParseStartsEmptyAndIsReported() {
        path.writeText("""{"expiries":{"clip":"yesterday"}}""")

        assertEquals(emptyMap(), seen().expiries.value)
        assertEquals(1, unreadable.size)
    }

    @Test
    fun brokenJsonStartsEmptyAndIsReported() {
        path.writeText("{")

        assertEquals(emptyMap(), seen().expiries.value)
        assertEquals(1, unreadable.size)
    }

    @Test
    fun aFailedWriteIsReportedKeepsTheStateAndLeavesNoTempFile() = runBlocking {
        path.createDirectories().resolve("occupied").writeText("x")
        val file = seen()

        file.update { it + ("clip" to expiry) }

        assertEquals(1, unwritable.size)
        assertEquals(mapOf("clip" to expiry), file.expiries.value)
        assertEquals(emptyList(), dir.listDirectoryEntries("*.tmp"))
    }

    @Test
    fun aDirectoryThatCannotBeCreatedIsReportedWithoutThrowing() = runBlocking {
        val blocker = dir.resolve("blocker").also { it.writeText("x") }
        val file = seen(blocker.resolve("nested").resolve("seen_media.json"))

        file.update { it + ("clip" to expiry) }

        assertEquals(1, unwritable.size)
    }
}
