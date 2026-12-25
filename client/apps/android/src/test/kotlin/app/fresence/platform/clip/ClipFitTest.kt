package app.fresence.platform.clip

import app.fresence.client.runtime.Logger
import app.fresence.model.MEDIA_MAX_BYTES
import app.fresence.ui.clip.ClipCut
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

internal object SilentLog : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
}

class ClipFitTest {
    private val dir = File.createTempFile("clipfit", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    private val cut = ClipCut(0.seconds, 5.seconds)

    private fun file(bytes: Long): File = File.createTempFile("clip", ".mp4", dir).also { RandomAccessFile(it, "rw").use { f -> f.setLength(bytes) } }

    private fun fit(recorded: File, cut: ClipCut?, encoder: ClipEncoder): File? =
        runBlocking { fitClip(recorded, cut, { File.createTempFile("out", ".mp4", dir) }, encoder, SilentLog) }

    private fun writes(bytes: Long) = ClipEncoder { _, target, _, _ -> RandomAccessFile(target, "rw").use { it.setLength(bytes) } }

    @Test
    fun aFailedTrimKeepsTheRecording() {
        val recorded = file(1000)

        val result = fit(recorded, cut) { _, _, _, _ -> throw IOException("encoder died") }

        assertNull(result)
        assertTrue(recorded.exists())
        assertEquals(1, dir.listFiles().orEmpty().size)
    }

    @Test
    fun aFailedFitPassKeepsOnlyTheRecording() {
        val recorded = file(1000)
        var passes = 0

        val result = fit(recorded, cut) { _, target, _, _ ->
            if (passes++ == 0) RandomAccessFile(target, "rw").use { it.setLength(MEDIA_MAX_BYTES + 1L) } else throw IOException("encoder died")
        }

        assertNull(result)
        assertEquals(2, passes)
        assertEquals(listOf(recorded), dir.listFiles().orEmpty().toList())
    }

    @Test
    fun aSuccessfulTrimKeepsTheRecordingForTheCaller() {
        val recorded = file(1000)

        val result = fit(recorded, cut, writes(500))

        assertNotNull(result)
        assertEquals(500, result.length())
        assertEquals(setOf(recorded, result), dir.listFiles().orEmpty().toSet())
    }

    @Test
    fun aRecordingThatFitsIsSentAsIs() {
        val recorded = file(1000)

        assertEquals(recorded, fit(recorded, null) { _, _, _, _ -> throw IOException("not expected") })
    }

    @Test
    fun anOversizedTrimIsEncodedAgainAtALowerBitrate() {
        val recorded = file(1000)
        val bitrates = mutableListOf<Int>()
        var passes = 0

        val result = fit(recorded, cut) { _, target, _, bitrate ->
            bitrates += bitrate
            RandomAccessFile(target, "rw").use { it.setLength(if (passes++ == 0) MEDIA_MAX_BYTES * 2L else 500) }
        }

        assertNotNull(result)
        assertEquals(500, result.length())
        assertTrue(bitrates[1] < bitrates[0])
        assertEquals(setOf(recorded, result), dir.listFiles().orEmpty().toSet())
    }
}
