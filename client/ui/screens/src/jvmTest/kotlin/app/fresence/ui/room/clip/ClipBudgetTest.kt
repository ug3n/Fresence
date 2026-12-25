package app.fresence.ui.room.clip

import app.fresence.model.MAX_CLIP_BYTES
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.DurationUnit

private const val ENCODER_OVERSHOOT = 1.4
private const val BITS_PER_BYTE = 8

private fun clipBytesAtWorst(length: Duration): Long =
    ((CLIP_VIDEO_BITRATE * ENCODER_OVERSHOOT + CLIP_AUDIO_BITRATE) * length.toDouble(DurationUnit.SECONDS) / BITS_PER_BYTE).toLong()

class ClipBudgetTest {
    @Test
    fun longestRecordingFitsEvenWhenTheEncoderOvershoots() {
        assertTrue(clipFits(clipBytesAtWorst(ClipMaxLength)), "${clipBytesAtWorst(ClipMaxLength)} bytes")
    }

    @Test
    fun aGalleryVideoOf1080x1920IsSentAt406x720() {
        assertEquals(406 to 720, clipSize(1080 to 1920))
    }

    @Test
    fun aSmallerSourceIsNotUpscaled() {
        assertEquals(480 to 360, clipSize(480 to 360))
    }

    @Test
    fun oversizedClipIsReencodedBelowTheLimit() {
        val encodedAt = CLIP_VIDEO_BITRATE
        val overshot = MAX_CLIP_BYTES * 3L / 2

        val bitrate = clipBitrateToFit(overshot, encodedAt)

        val reencoded = overshot * bitrate / encodedAt
        assertTrue(clipFits(reencoded), "$reencoded bytes at $bitrate bit/s")
        assertTrue(bitrate > encodedAt / 2)
    }

    @Test
    fun clipUnderTheLimitKeepsItsBitrate() {
        assertEquals(CLIP_VIDEO_BITRATE, clipBitrateToFit(MAX_CLIP_BYTES / 4L, CLIP_VIDEO_BITRATE))
    }

    @Test
    fun aClipThatFitsIsEncodedOnce() = runBlocking {
        val bitrates = mutableListOf<Int>()
        val reported = mutableListOf<Float>()

        encodeToFit({ bitrate, onProgress ->
            bitrates += bitrate
            onProgress(1f)
        }, { MAX_CLIP_BYTES / 2L }, { reported += it })

        assertEquals(listOf(CLIP_VIDEO_BITRATE), bitrates)
        assertEquals(1f, reported.last())
    }

    @Test
    fun anOversizedClipIsEncodedAgainAtAFittedBitrateWithProgressStillRising() = runBlocking {
        val bitrates = mutableListOf<Int>()
        val reported = mutableListOf<Float>()
        val refits = mutableListOf<Pair<Long, Int>>()
        val overshot = MAX_CLIP_BYTES * 3L / 2

        encodeToFit(
            encode = { bitrate, onProgress ->
                bitrates += bitrate
                onProgress(0.5f)
                onProgress(1f)
            },
            sizeOf = { overshot },
            progress = { reported += it },
            onRefit = { bytes, bitrate -> refits += bytes to bitrate },
        )

        assertEquals(listOf(CLIP_VIDEO_BITRATE, clipBitrateToFit(overshot, CLIP_VIDEO_BITRATE)), bitrates)
        assertEquals(listOf(overshot to bitrates[1]), refits)
        assertEquals(reported.sorted(), reported)
        assertEquals(1f, reported.last())
    }
}
