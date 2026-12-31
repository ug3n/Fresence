package app.fresence.card.tile

import kotlinx.coroutines.test.TestScope
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnimatedImageTest {
    private val frameClock = TestScope()
    private val image = AnimatedImage(
        Codec.makeFromData(Data.makeFromBytes(javaClass.getResource("/animated.gif")!!.readBytes())),
        scope = frameClock,
    )
    private val canvas = Surface.makeRasterN32Premul(image.width, image.height).canvas

    @Test
    fun freesReplacedFrameAtNextDraw() {
        image.draw(canvas)
        val first = image.shown
        awaitFrameAfter(first)
        assertFalse(first.isClosed)
        image.draw(canvas)
        assertTrue(first.isClosed)
        assertFalse(image.shown.isClosed)
    }

    @Test
    fun freesEveryReplacedFrameWhileLooping() {
        val seen = mutableListOf<Image>()
        repeat(20) {
            seen += image.shown
            image.draw(canvas)
            awaitFrameAfter(seen.last())
        }
        image.draw(canvas)
        assertTrue(seen.all { it.isClosed })
    }

    private fun awaitFrameAfter(frame: Image) {
        frameClock.testScheduler.advanceUntilIdle()
        check(image.shown !== frame) { "animated_image_frame_stuck" }
    }
}
