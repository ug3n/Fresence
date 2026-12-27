package app.fresence.devcapture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds

private const val FRAME_US = 33_333L
private const val GOP_FRAMES = 30
private const val WINDOW_US = 20_000_000L

private fun sample(index: Int, keyframe: Boolean = index % GOP_FRAMES == 0) = VideoSample(index * FRAME_US, keyframe, byteArrayOf(index.toByte()))

class SampleRingTest {
    private val ring = SampleRing()

    @Test
    fun `a clip starts at a keyframe and reaches back at least 20 seconds`() {
        repeat(30 * GOP_FRAMES) { ring.add(sample(it)) }
        val clip = ring.clip()!!
        val newest = clip.samples.last().ptsUs
        assertTrue(clip.samples.first().keyframe)
        assertTrue(newest - clip.samples.first().ptsUs >= WINDOW_US)
        assertTrue(newest - clip.samples.first().ptsUs < WINDOW_US + GOP_FRAMES * FRAME_US)
    }

    @Test
    fun `the oldest group is kept while it is still inside the window`() {
        repeat(20 * GOP_FRAMES - 1) { ring.add(sample(it)) }
        assertEquals(0L, ring.clip()!!.samples.first().ptsUs)
    }

    @Test
    fun `memory stays bounded while samples keep coming`() {
        repeat(300 * GOP_FRAMES) { ring.add(sample(it)) }
        assertTrue(ring.clip()!!.samples.size <= 21 * GOP_FRAMES + GOP_FRAMES)
    }

    @Test
    fun `samples before the first keyframe are dropped`() {
        ring.add(sample(1, keyframe = false))
        assertNull(ring.clip())
        ring.add(sample(2, keyframe = true))
        ring.add(sample(3, keyframe = false))
        assertEquals(listOf(2L * FRAME_US, 3L * FRAME_US), ring.clip()!!.samples.map { it.ptsUs })
    }

    @Test
    fun `the video starts at the presentation time of its first keyframe in nanoseconds`() {
        repeat(25 * GOP_FRAMES) { ring.add(sample(it)) }
        val clip = ring.clip()!!
        assertEquals(clip.samples.first().ptsUs * 1000, clip.startNs)
    }

    @Test
    fun `a clip lasts from its first frame to its last`() {
        repeat(3 * GOP_FRAMES + 1) { ring.add(sample(it)) }
        assertEquals((3 * GOP_FRAMES * FRAME_US).microseconds, ring.clip()!!.duration)
    }

    @Test
    fun `an empty ring has no clip`() {
        assertNull(ring.clip())
    }

    @Test
    fun `at 120 fps the clip keeps every kept frame in arrival order and loses none inside the window`() {
        val frameUs = 8_333L
        val gop = 120
        repeat(40 * gop) { ring.add(VideoSample(it * frameUs, it % gop == 0, byteArrayOf())) }
        val samples = ring.clip()!!.samples
        assertEquals(samples.map { it.ptsUs }.sorted(), samples.map { it.ptsUs })
        assertTrue(samples.zipWithNext().all { (a, b) -> b.ptsUs - a.ptsUs == frameUs })
        val newest = 40 * gop - 1
        assertTrue(samples.last().ptsUs == newest * frameUs)
        assertTrue(samples.last().ptsUs - samples.first().ptsUs >= WINDOW_US)
    }
}
