package app.fresence.platform.clip

import androidx.camera.video.VideoRecordEvent
import app.fresence.ui.platform.ClipResult
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class DetachedTakeTest {
    private val dir = File.createTempFile("detached", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    private var fits = true
    private var joins = true

    private fun file(): File = File.createTempFile("clip", ".mp4", dir)

    private fun take() = Take(
        ClipParts(
            newTarget = ::file,
            joiner = { _, target ->
                if (!joins) throw IOException("export died")
                target.writeText("joined")
                listOf(1.seconds)
            },
            lengthOf = { 2.seconds },
            log = SilentLog,
        ),
    ) { recorded, _ -> recorded.takeIf { fits } }

    private suspend fun closing(): Part = Part(file().apply { writeText("frames") }, SilentLog).also {
        it.recording = AutoCloseable {}
        it.status(bytes = 1, nanos = 1, streaming = true)
        it.close()
    }

    private fun Part.end() = finalized(PartEnd(VideoRecordEvent.Finalize.ERROR_NONE, 1.seconds))

    @Test
    fun aFinishWaitsForTheRecorderToEndTheFile() = runTest {
        val part = closing()
        val finish = async { DetachedTake(part, take()).finish() }
        runCurrent()
        assertFalse(finish.isCompleted)

        part.end()

        assertEquals(ClipResult.Done(part.file.path), finish.await())
    }

    @Test
    fun aFinishThatTimedOutSucceedsOnceTheRecorderEnds() = runTest {
        val part = closing()
        val clip = DetachedTake(part, take())
        assertIs<ClipResult.Failed>(clip.finish())
        assertTrue(part.file.exists())

        part.end()

        assertEquals(ClipResult.Done(part.file.path), clip.finish())
    }

    @Test
    fun aFailedFitOrJoinKeepsThePartsForTheNextFinish() = runTest {
        val take = take()
        val first = closing().also { it.end() }
        take.close(first)
        val second = closing().also { it.end() }
        val clip = DetachedTake(second, take)

        joins = false
        assertIs<ClipResult.Failed>(clip.finish())
        joins = true
        fits = false
        assertIs<ClipResult.Failed>(clip.finish())
        assertTrue(first.file.exists() && second.file.exists())

        fits = true
        assertIs<ClipResult.Done<String>>(clip.finish())
    }

    @Test
    fun aDiscardDeletesOnlyItsOwnFiles() = runTest {
        val kept = closing().also { it.end() }
        val dropped = closing().also { it.end() }
        val other = DetachedTake(kept, take())

        DetachedTake(dropped, take()).discard()

        assertFalse(dropped.file.exists())
        assertEquals(ClipResult.Done(kept.file.path), other.finish())
    }

    @Test
    fun aDeliveredClipKeepsItsSentFileUntilItIsDiscarded() = runTest {
        val part = closing().also { it.end() }
        val clip = DetachedTake(part, take())
        clip.finish()

        clip.delivered()
        assertTrue(part.file.exists())
        clip.discard()

        assertFalse(part.file.exists())
    }
}
