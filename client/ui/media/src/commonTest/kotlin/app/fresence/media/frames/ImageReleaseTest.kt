package app.fresence.media.frames

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageReleaseTest {
    private val release = ImageRelease(heldLimit = 4)

    private fun acquire(vararg seqs: Int) = seqs.forEach(release::acquired)

    private fun draw(seq: Int, at: Long): List<Int> {
        assertTrue(release.published(seq), "frame $seq was handed back before it was shown")
        return release.drawn(seq, at)
    }

    @Test
    fun aDrawnFrameIsNotHandedBackToTheDecoderBeforeItsFrameRenders() {
        acquire(0, 1, 2)
        draw(0, at = 100)
        assertEquals(emptyList(), draw(1, at = 116))

        assertEquals(emptyList(), release.makeRoom())
        acquire(3)
        assertEquals(emptyList(), release.rendered(startedAt = 110))
        assertEquals(listOf(0), release.rendered(startedAt = 120))
    }

    @Test
    fun theFrameOnScreenStaysWithTheDisplayAfterAnyNumberOfRenderedFrames() {
        acquire(0, 1)
        draw(0, at = 100)
        draw(1, at = 116)

        assertEquals(listOf(0), release.rendered(startedAt = 1_000))
        assertEquals(emptyList(), release.rendered(startedAt = 2_000))
    }

    @Test
    fun aFrameNeverDrawnGoesBackAtOnceWhenANewerOneIsDrawn() {
        acquire(0, 1, 2)
        draw(0, at = 100)

        assertEquals(listOf(1), draw(2, at = 116))
    }

    @Test
    fun theFrameOnScreenIsKeptWhenTheDecoderHasNoFreeImage() {
        acquire(0, 1, 2, 3)
        draw(0, at = 100)

        assertEquals(listOf(1), release.makeRoom())
    }

    @Test
    fun aFrameHandedBackBeforeItsTurnIsNotShown() {
        acquire(0, 1, 2, 3)
        draw(0, at = 100)
        release.makeRoom()

        assertFalse(release.published(1))
        assertTrue(release.published(2))
    }

    @Test
    fun aFrameAboutToBeDrawnIsKeptAndTheReplacedOneNeverDrawnGoesFirst() {
        acquire(0, 1, 2, 3)
        draw(0, at = 100)
        listOf(1, 2, 3).forEach(release::published)

        assertEquals(listOf(1), release.makeRoom())
        acquire(4)
        release.published(4)
        assertEquals(listOf(2), release.makeRoom())
    }

    @Test
    fun theLastFrameWaitingToBeShownIsKeptSinceNoOtherMayCome() {
        acquire(0, 1, 2, 3)
        (0..2).forEach { draw(it, at = 100L + it) }

        assertEquals(listOf(0), release.makeRoom())
        assertTrue(release.published(3))
    }

    @Test
    fun withEveryFrameDrawnAndNoneRenderedTheOldestGoesAndTheNewestStays() {
        acquire(0, 1, 2, 3)
        (0..3).forEach { draw(it, at = 100L + it) }

        assertEquals(listOf(0), release.makeRoom())
        assertEquals(listOf(1, 2), release.rendered(startedAt = 1_000))
    }

    @Test
    fun aFrameDrawnTwiceIsSupersededOnlyByANewerFrame() {
        acquire(0, 1)
        draw(0, at = 100)
        draw(0, at = 108)

        assertEquals(emptyList(), release.rendered(startedAt = 1_000))
    }

    @Test
    fun aRestartedLoopStartsFromAnEmptyLedger() {
        acquire(0, 1)
        draw(0, at = 100)
        release.clear()

        acquire(2)
        assertEquals(emptyList(), draw(2, at = 200))
        assertEquals(emptyList(), release.rendered(startedAt = 1_000))
    }
}
