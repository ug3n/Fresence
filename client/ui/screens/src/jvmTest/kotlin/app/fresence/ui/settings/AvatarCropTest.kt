package app.fresence.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import app.fresence.model.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AvatarCropTest {
    @Test
    fun startsCenteredFillingTheCircle() {
        val landscape = clampCrop(IntSize(800, 600), 300f)
        assertEquals(CropTransform(Offset.Zero, 0.5f), landscape)
        assertEquals(CropRect(100, 0, 600), cropRect(IntSize(800, 600), 300f, landscape.offset, landscape.scale, 1f))

        val portrait = clampCrop(IntSize(600, 800), 300f)
        assertEquals(CropTransform(Offset.Zero, 0.5f), portrait)
        assertEquals(CropRect(0, 100, 600), cropRect(IntSize(600, 800), 300f, portrait.offset, portrait.scale, 1f))
    }

    @Test
    fun zoomingOutStopsAtCoverAndClampsTheOldPan() {
        assertEquals(CropTransform(Offset(50f, 0f), 0.5f), clampCrop(IntSize(800, 600), 300f, Offset(500f, 500f), 0.1f))
    }

    @Test
    fun draggingStopsAtEachImageEdge() {
        val image = IntSize(800, 600)
        assertEquals(CropTransform(Offset(250f, 150f), 1f), clampCrop(image, 300f, Offset(999f, 999f), 1f))
        assertEquals(CropTransform(Offset(-250f, -150f), 1f), clampCrop(image, 300f, Offset(-999f, -999f), 1f))
        assertEquals(CropRect(0, 0, 300), cropRect(image, 300f, Offset(999f, 999f), 1f, 1f))
        assertEquals(CropRect(500, 300, 300), cropRect(image, 300f, Offset(-999f, -999f), 1f, 1f))
    }

    @Test
    fun mapsThePreviewSquareToTheUprightSource() {
        val preview = IntSize(1024, 768)
        val initial = clampCrop(preview, 384f)
        assertEquals(CropRect(500, 0, 3000), cropRect(preview, 384f, initial.offset, initial.scale, 4000f / 1024f))
        assertEquals(CropRect(1000, 1000, 1500), cropRect(preview, 384f, Offset(64f, -64f), 1f, 4000f / 1024f))
    }

    @Test
    fun anOddNumberOfQuarterTurnsSwapsTheImageSides() {
        val image = IntSize(1024, 768)
        assertEquals(image, image.turned(0))
        assertEquals(IntSize(768, 1024), image.turned(1))
        assertEquals(image, image.turned(2))
        assertEquals(IntSize(768, 1024), image.turned(3))
    }

    @Test
    fun roundingAtTheSourceEdgeKeepsTheSquareInside() {
        val rect = cropRect(IntSize(1024, 767), 333f, Offset(-10000f, -10000f), 0.8f, 4000f / 1024f)
        assertEquals(4000, rect.left + rect.size)
        assertEquals(2996, rect.top + rect.size)
        assertTrue(rect.left >= 0 && rect.top >= 0)
    }

    @Test
    fun zoomKeepsThePixelUnderTheGestureCentroid() {
        val image = IntSize(800, 600)
        val initial = CropTransform(Offset(20f, -10f), 1f)
        val centroid = Offset(40f, 30f)
        val next = transformCrop(image, 300f, initial, centroid, Offset.Zero, 2f)
        assertEquals((centroid - initial.offset) / initial.scale, (centroid - next.offset) / next.scale)
        assertEquals(CropTransform(Offset(0f, -50f), 2f), next)
    }

    @Test
    fun zoomAtCoverDoesNotDriftTowardTheCentroid() {
        val image = IntSize(800, 600)
        val initial = clampCrop(image, 300f)
        assertEquals(initial, transformCrop(image, 300f, initial, Offset(60f, 40f), Offset.Zero, 0.5f))
    }
}
