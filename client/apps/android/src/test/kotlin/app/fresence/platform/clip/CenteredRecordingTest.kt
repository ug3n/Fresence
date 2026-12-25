package app.fresence.platform.clip

import kotlin.test.Test
import kotlin.test.assertContentEquals

private fun matrix(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = floatArrayOf(a, b, 0f, 0f, c, d, 0f, 0f, 0f, 0f, 1f, 0f, x, y, 0f, 1f)

// A 1024x768 camera frame as SurfaceTexture hands it over, upside down; the recording is 768x768 of it.
private val frame = matrix(1f, 0f, 0f, -1f, 0f, 1f)

private fun centered(crop: FloatArray) = crop.copyOf().also { centerCrop(it, frame) }

class CenteredRecordingTest {
    @Test
    fun aRecordingIsNotLeftOffCenterByTheCropAnchoredAtTheOriginAfterAFlip() {
        assertContentEquals(matrix(0.75f, 0f, 0f, -1f, 0.125f, 1f), centered(matrix(0.75f, 0f, 0f, -1f, 0f, 1f)))
    }

    @Test
    fun aRotatedAndMirroredRecordingIsNotLeftOffCenterEither() {
        assertContentEquals(matrix(0f, -1f, -0.75f, 0f, 0.875f, 1f), centered(matrix(0f, -1f, -0.75f, 0f, 0.75f, 1f)))
        assertContentEquals(matrix(-0.75f, 0f, 0f, -1f, 0.875f, 1f), centered(matrix(-0.75f, 0f, 0f, -1f, 1f, 1f)))
    }

    @Test
    fun aCenteredCropIsLeftAsItIs() {
        val crop = matrix(0f, -1f, -0.75f, 0f, 0.875f, 1f)

        assertContentEquals(crop, centered(crop))
    }
}
