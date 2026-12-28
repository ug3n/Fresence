package app.fresence.desktop.ffmpeg

import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val COLOR_TOLERANCE = 24

private class Probe(val clip: String, val x: Int, val y: Int, val rgb: List<Int>) {
    override fun toString() = "$clip at $x,$y expecting $rgb"
}

// Colors ffmpeg's own autorotate gives at these points of the upright 72x128 frame.
private val UPRIGHT_PROBES = listOf(
    Probe("sideways90.mp4", 8, 8, listOf(0, 255, 255)),
    Probe("sideways90.mp4", 60, 20, listOf(218, 86, 231)),
    Probe("sideways90.mp4", 30, 100, listOf(1, 60, 2)),
    Probe("sideways90.mp4", 10, 120, listOf(198, 113, 58)),
    Probe("sideways270.mp4", 8, 8, listOf(253, 0, 0)),
    Probe("sideways270.mp4", 60, 20, listOf(47, 54, 0)),
    Probe("sideways270.mp4", 30, 100, listOf(176, 0, 252)),
    Probe("sideways270.mp4", 10, 120, listOf(2, 255, 255)),
)

private class Card(name: String) : Mixer.Info(name, "", "", "")

class FfmpegClipDecoderTest {
    @Test
    fun anHevcClipGivesAFirstFrameAndPlays() = runBlocking {
        val clip = fixture("hevc.mp4").path

        val first = assertNotNull(FfmpegClipDecoder.firstFrame(clip))
        assertEquals(128 to 72, first.width to first.height)
        assertTrue(FfmpegClipDecoder.hasSound(clip))

        val shown = mutableListOf<Duration>()
        FfmpegClipDecoder.play(clip, sound = false, limit = 1.5.seconds, pausedAt = MutableStateFlow(null)) { _, at, _ -> shown += at }

        assertTrue(shown.size >= 8, "shown ${shown.size} frames")
    }

    @Test
    fun aClipWithSoundStillShowsItsVideoWhenNoAudioLineOpens() = runBlocking {
        val clip = fixture("hevc.mp4").path
        val opener = FfmpegClipAudio.open
        FfmpegClipAudio.open = { throw LineUnavailableException("line with format PCM_SIGNED 44100.0 Hz, 16 bit, mono not supported") }

        val shown = mutableListOf<Duration>()
        try {
            FfmpegClipDecoder.play(clip, sound = true, limit = null, pausedAt = MutableStateFlow(null)) { _, at, _ -> shown += at }
        } finally {
            FfmpegClipAudio.open = opener
        }

        assertTrue(shown.size >= 8, "shown ${shown.size} frames")
    }

    @Test
    fun aClipIsNotSilentOnAMachineWhoseFirstSoundCardIsNotTheOutput() {
        val mixers = arrayOf<Mixer.Info>(Card("Loopback [plughw:0,0]"), Card("alsa_playback.java [default]"))

        assertEquals("alsa_playback.java [default]", systemOutput(mixers)?.name)
        assertNull(systemOutput(arrayOf(Card("Primary Sound Driver"))))
    }

    @Test
    fun aClipStoredSidewaysIsPlayedUprightAtTheClipSize() = runBlocking {
        val sizes = mutableSetOf<Pair<Int, Int>>()
        FfmpegClipDecoder.play(fixture("sideways90-large.mp4").path, sound = false, limit = 0.2.seconds, pausedAt = MutableStateFlow(null)) { frame, _, _ ->
            sizes += frame.width to frame.height
        }
        assertEquals(setOf(406 to 720), sizes)
    }

    @Test
    fun aClipStoredSidewaysIsDecodedUprightAndTurnedTheWayFfmpegTurnsIt() = runBlocking {
        for ((clip, probes) in UPRIGHT_PROBES.groupBy { it.clip }) {
            val first = assertNotNull(FfmpegClipDecoder.firstFrame(fixture(clip).path))
            assertEquals(72 to 128, first.width to first.height, clip)
            val pixels = first.toPixelMap()
            for (probe in probes) {
                val shown = pixels[probe.x, probe.y]
                val actual = listOf(shown.red, shown.green, shown.blue).map { (it * 255).roundToInt() }
                assertTrue(actual.indices.all { abs(actual[it] - probe.rgb[it]) <= COLOR_TOLERANCE }, "$probe: got $actual")
            }
        }
    }

    private fun fixture(name: String): File = Files.createTempFile("fresence-clip-", ".${File(name).extension}").toFile().apply {
        deleteOnExit()
        writeBytes(FfmpegClipDecoderTest::class.java.getResourceAsStream("/clips/$name")!!.use { it.readBytes() })
    }
}
