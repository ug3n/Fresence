package app.fresence.platform.clip

import androidx.camera.video.VideoRecordEvent
import app.fresence.ui.platform.ClipTake
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ClipPartsTest {
    private val dir = File.createTempFile("clipparts", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    private var joins = 0
    private var joinFails = false
    private var unreadable: (File) -> Boolean = { false }

    private fun file(): File = File.createTempFile("clip", ".mp4", dir)

    private val parts = ClipParts(
        newTarget = ::file,
        joiner = { _, target ->
            joins++
            if (joinFails) throw IOException("export died")
            target.writeText("joined")
            listOf(1.seconds)
        },
        lengthOf = { if (unreadable(it)) null else 2.seconds },
        log = SilentLog,
    )

    private fun part(error: Int? = VideoRecordEvent.Finalize.ERROR_NONE): Part = Part(file().apply { writeText("frames") }, SilentLog).also { part ->
        part.recording = AutoCloseable { if (error != null) part.finalized(PartEnd(error, 1.seconds)) }
    }

    @Test
    fun aStopRightAfterAFlipWaitsForTheNewCameraToWrite() = runTest {
        var closed = false
        val part = Part(file(), SilentLog)
        part.recording = AutoCloseable {
            closed = true
            part.finalized(PartEnd(VideoRecordEvent.Finalize.ERROR_NONE, 1.seconds))
        }
        part.status(bytes = 1, nanos = 1, streaming = true)
        part.switchCamera()

        val stop = launch { part.stop() }
        part.status(bytes = 2, nanos = 1, streaming = true)
        runCurrent()
        assertFalse(closed)

        part.status(bytes = 3, nanos = 2, streaming = true)
        stop.join()
        assertTrue(closed)
    }

    @Test
    fun aFailedJoinKeepsEveryPartAndTheNextCallJoinsAgain() = runTest {
        val recorded = listOf(part(), part()).onEach { parts.close(it) }
        joinFails = true

        assertNull(parts.take())
        assertTrue(recorded.all { it.file.exists() })

        joinFails = false
        assertNotNull(parts.take())
        assertEquals(2, joins)
    }

    @Test
    fun anExportThatCannotBeReadIsMadeAgain() = runTest {
        val recorded = listOf(part(), part()).onEach { parts.close(it) }
        unreadable = { file -> recorded.none { it.file == file } }

        assertNull(parts.take())

        unreadable = { false }
        val take: ClipTake? = parts.take()
        assertNotNull(take)
        assertEquals(2, joins)
    }

    @Test
    fun aPartCutShortByStorageOrALimitStaysInTheTake() = runTest {
        val errors = listOf(
            VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE,
            VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
            VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
        )
        val recorded = errors.map { part(it) }.onEach { parts.close(it) }

        assertTrue(recorded.all { it.file.exists() })
        assertEquals(3.seconds, parts.length)
    }

    @Test
    fun aPartEndedByAnEncoderOrRecorderErrorIsNotDeleted() = runTest {
        val errors = listOf(VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED, VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR)
        val recorded = errors.map { part(it) }.onEach { parts.close(it) }

        assertTrue(recorded.all { it.file.exists() })
        assertEquals(2.seconds, parts.length)
    }

    @Test
    fun anUnreadablePartOfAFailedRecordingStaysOnDiskOutsideTheTake() = runTest {
        val broken = part(VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED)
        unreadable = { it == broken.file }

        parts.close(broken)
        parts.clear()

        assertTrue(broken.file.exists())
        assertEquals(Duration.ZERO, parts.length)
    }

    @Test
    fun aPartStillBeingFinalizedIsNeitherDeletedNorJoined() = runTest {
        val unfinished = part(error = null)

        parts.close(unfinished)

        assertTrue(unfinished.file.exists())
        assertTrue(parts.isEmpty)
        assertEquals(Duration.ZERO, parts.length)
    }
}
