package app.fresence.desktop.ffmpeg

import androidx.compose.ui.graphics.asSkiaBitmap
import org.bytedeco.javacv.Frame
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

private const val PIXEL_BYTES = 4

class FramePixelsTest {
    private fun solidFrame(shade: Byte): Frame {
        val buffer = ByteBuffer.allocateDirect(PIXEL_BYTES).apply {
            repeat(PIXEL_BYTES) { put(shade) }
            rewind()
        }
        return Frame().apply {
            imageWidth = 1
            imageHeight = 1
            imageStride = PIXEL_BYTES
            image = arrayOf(buffer)
        }
    }

    private fun FramePixels.show(frame: Frame) = apply { copy(frame) }.publish().asSkiaBitmap()

    @Test
    fun alternatesBetweenTwoBitmapsInsteadOfAllocatingPerFrame() {
        val pixels = FramePixels(1, 1)
        val first = pixels.show(solidFrame(0x10.toByte()))
        val second = pixels.show(solidFrame(0x20.toByte()))
        val third = pixels.show(solidFrame(0x30.toByte()))
        assertNotSame(first, second)
        assertSame(first, third)
        assertEquals(0x30.toByte(), first.readPixels()!![0])
    }

    @Test
    fun copyingTheNextFrameLeavesTheShownBitmapsIntact() {
        val pixels = FramePixels(1, 1)
        val first = pixels.show(solidFrame(0x10.toByte()))
        val second = pixels.show(solidFrame(0x20.toByte()))
        pixels.copy(solidFrame(0x30.toByte()))
        pixels.copy(solidFrame(0x40.toByte()))
        assertEquals(0x10.toByte(), first.readPixels()!![0])
        assertEquals(0x20.toByte(), second.readPixels()!![0])
    }
}
