package app.fresence.desktop

import app.fresence.card.tile.AnimatedDecoder
import app.fresence.card.tile.AnimatedImage
import app.fresence.desktop.ffmpeg.image
import coil3.BitmapImage
import coil3.PlatformContext
import coil3.decode.ImageSource
import coil3.request.Options
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

private const val RED = 0xFFFF0000.toInt()
private const val BLUE = 0xFF0000FF.toInt()
private const val FRAME_DELAY_CS = 5
private const val WAIT_MS = 2000L

class AnimatedImageTest {
    private fun gif(vararg pixels: Int, side: Int = 1): ByteArray {
        val screen = ints(side and 0xFF, side shr 8)
        val header = bytes("GIF89a") + screen + screen + ints(0x80, 0, 0) + ints(0xFF, 0, 0, 0, 0, 0xFF)
        val loopForever = ints(0x21, 0xFF, 0x0B) + bytes("NETSCAPE2.0") + ints(3, 1, 0, 0, 0)
        val frames = pixels.map { index ->
            val control = ints(0x21, 0xF9, 4, 0, FRAME_DELAY_CS, 0, 0, 0)
            val descriptor = ints(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0)
            val lzw = if (index == 0) ints(2, 2, 0x44, 0x01, 0) else ints(2, 2, 0x4C, 0x01, 0)
            control + descriptor + lzw
        }
        return frames.fold(header + loopForever) { all, frame -> all + frame } + ints(0x3B)
    }

    private fun bytes(text: String) = text.encodeToByteArray()
    private fun ints(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun decode(data: ByteArray) = runBlocking {
        val source = ImageSource(Buffer().write(data), FileSystem.SYSTEM)
        AnimatedDecoder(source, Options(PlatformContext.INSTANCE)).decode().image
    }

    private fun drawnColor(image: coil3.Image): Int {
        val bitmap = Bitmap().apply { allocN32Pixels(1, 1) }
        image.draw(Canvas(bitmap))
        return bitmap.getColor(0, 0)
    }

    @Test
    fun playsGifFramesInTurn() {
        val image = assertIs<AnimatedImage>(decode(gif(0, 1)))
        assertEquals(RED, drawnColor(image))
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (drawnColor(image) != BLUE && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(BLUE, drawnColor(image))
    }

    @Test
    fun aGifOverThePixelBudgetIsRefusedBeforeItsPixelsAreAllocated() {
        assertFailsWith<IllegalArgumentException> { decode(gif(0, 1, side = 20_000)) }
    }

    @Test
    fun singleFrameGifStaysStill() {
        assertIs<BitmapImage>(decode(gif(1)))
    }
}
