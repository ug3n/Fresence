package app.fresence.ui.offer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import app.fresence.uikit.theme.QrInk
import io.github.alexzhirkevich.qrose.matrix.Matrix2D
import io.github.alexzhirkevich.qrose.matrix.qr.QrEncoder
import kotlin.math.roundToInt

private const val MODULE_CORNER = 0.45f
private const val EYE_CORNER = 0.3f
private const val EYE = 7
private const val EYE_RING = 5
private const val EYE_BALL = 3
private const val MODULE_PX = 10f

@Composable
fun rememberOfferQr(text: String): Painter = remember(text) { QrPainter(QrEncoder().encode(text)) }

/** Dark modules that touch in a column are one shape: a path takes a call into Skia per shape, which is slow from wasm. */
internal class QrPainter(private val code: Matrix2D) : Painter() {
    private val path = code.path()
    private var image: ImageBitmap? = null

    override val intrinsicSize = Size(code.width * MODULE_PX, code.height * MODULE_PX)

    override fun DrawScope.onDraw() {
        val side = size.minDimension.roundToInt()
        if (side <= 0) return
        val drawn = image?.takeIf { it.width == side } ?: drawn(side).also { image = it }
        drawImage(drawn)
    }

    private fun drawn(side: Int) = ImageBitmap(side, side).also {
        val canvas = Canvas(it)
        canvas.scale(side.toFloat() / code.width)
        canvas.drawPath(path, Paint().apply { color = QrInk })
    }
}

private fun Matrix2D.path() = Path().apply {
    fillType = PathFillType.EvenOdd
    val far = width - EYE
    for (eye in listOf(Offset.Zero, Offset(far.toFloat(), 0f), Offset(0f, far.toFloat()))) addEye(eye)
    for (x in 0 until width) {
        var top = 0
        while (top < height) {
            if (!dark(x, top)) {
                top++
                continue
            }
            var bottom = top
            while (dark(x, bottom + 1)) bottom++
            addRoundRect(
                RoundRect(
                    Rect(x.toFloat(), top.toFloat(), x + 1f, bottom + 1f),
                    topLeft = corner(dark(x - 1, top)),
                    topRight = corner(dark(x + 1, top)),
                    bottomRight = corner(dark(x + 1, bottom)),
                    bottomLeft = corner(dark(x - 1, bottom)),
                ),
            )
            top = bottom + 1
        }
    }
}

private fun corner(joined: Boolean) = if (joined) CornerRadius.Zero else CornerRadius(MODULE_CORNER)

private fun Matrix2D.dark(x: Int, y: Int): Boolean {
    if (x !in 0 until width || y !in 0 until height) return false
    val left = x < EYE
    val top = y < EYE
    val inEye = left && top || left && y >= height - EYE || top && x >= width - EYE
    return !inEye && get(x, y)
}

private fun Path.addEye(at: Offset) {
    for (side in listOf(EYE, EYE_RING, EYE_BALL)) {
        val inset = (EYE - side) / 2f
        val radius = EYE_CORNER * if (side == EYE_RING) EYE_BALL else side
        addRoundRect(RoundRect(Rect(at + Offset(inset, inset), Size(side.toFloat(), side.toFloat())), CornerRadius(radius)))
    }
}
