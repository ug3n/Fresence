package app.fresence.media.frames

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageReleaseTest {
    private val release = ImageRelease(heldLimit = 4)

    private fun acquire(vararg seqs: Int) = seqs.forEach(release::acquired)

    @Test
    fun aDrawnFrameIsNotHandedBackToTheDecoderBeforeItsFrameRenders() {
        acquire(0, 1, 2)
        release.drawn(0, at = 100)
        assertEquals(emptyList(), release.drawn(1, at = 116))

        assertEquals(emptyList(), release.makeRoom())
        acquire(3)
        assertEquals(emptyList(), release.rendered(startedAt = 110))
        assertEquals(listOf(0), release.rendered(startedAt = 120))
    }

    @Test
    fun theFrameOnScreenStaysWithTheDisplayAfterAnyNumberOfRenderedFrames() {
        acquire(0, 1)
        release.drawn(0, at = 100)
        release.drawn(1, at = 116)

        assertEquals(listOf(0), release.rendered(startedAt = 1_000))
        assertEquals(emptyList(), release.rendered(startedAt = 2_000))
    }

    @Test
    fun aFrameNeverDrawnGoesBackAtOnceWhenANewerOneIsDrawn() {
        acquire(0, 1, 2)
        release.drawn(0, at = 100)

        assertEquals(listOf(1), release.drawn(2, at = 116))
    }

    @Test
    fun theOldestFrameIsForcedBackWhenTheDecoderHasNoFreeImage() {
        acquire(0, 1, 2, 3)
        release.drawn(0, at = 100)

        assertEquals(listOf(0), release.makeRoom())
    }

    @Test
    fun aFrameDrawnTwiceIsSupersededOnlyByANewerFrame() {
        acquire(0, 1)
        release.drawn(0, at = 100)
        release.drawn(0, at = 108)

        assertEquals(emptyList(), release.rendered(startedAt = 1_000))
    }

    @Test
    fun aRestartedLoopStartsFromAnEmptyLedger() {
        acquire(0, 1)
        release.drawn(0, at = 100)
        release.clear()

        acquire(2)
        assertEquals(emptyList(), release.drawn(2, at = 200))
        assertEquals(emptyList(), release.rendered(startedAt = 1_000))
    }
}
