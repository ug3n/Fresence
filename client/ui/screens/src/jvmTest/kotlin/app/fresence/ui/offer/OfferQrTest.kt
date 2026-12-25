package app.fresence.ui.offer

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.alexzhirkevich.qrose.matrix.qr.QrEncoder
import kotlin.test.Test
import kotlin.test.assertEquals

private const val LINK = "https://fresence.example/join#CjEKIGZyZXNlbmNlLWV4YW1wbGUtcm9vbS1rZXktMDEyMzQ1Njc4OTAxEg1mcmllbmRzLXJvb20"
private const val MODULE = 12
private const val EYE_END = 6

class OfferQrTest {
    private val code = QrEncoder().encode(LINK)
    private val side = code.width * MODULE

    @Test
    fun everyModuleOfTheLinkIsDrawn() {
        val pixels = drawn().toPixelMap()
        val last = code.width - 1
        val eyeEdges = setOf(0, EYE_END, last - EYE_END, last)
        val wrong = (0..last).flatMap { x -> (0..last).map { y -> x to y } }.filter { (x, y) ->
            val roundedEyeCorner = x in eyeEdges && y in eyeEdges && (x <= EYE_END || y <= EYE_END)
            !roundedEyeCorner && (pixels[x * MODULE + MODULE / 2, y * MODULE + MODULE / 2].alpha > 0.5f) != code[x, y]
        }
        assertEquals(emptyList(), wrong)
    }

    private fun drawn() = ImageBitmap(side, side).also {
        val size = Size(side.toFloat(), side.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(it), size) { with(QrPainter(code)) { draw(size) } }
    }
}
