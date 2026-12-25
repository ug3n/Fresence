package app.fresence.uikit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot

const val TEXT_CONTRAST_MIN = 3f
private const val LUMINANCE_OFFSET = 0.05f
private const val INK_DISTANCE_MIN = 6f
private const val QUANT_MASK = 0xF8

fun contrastRatio(a: Color, b: Color): Float {
    val high = maxOf(a.luminance(), b.luminance())
    val low = minOf(a.luminance(), b.luminance())
    return (high + LUMINANCE_OFFSET) / (low + LUMINANCE_OFFSET)
}

fun textOnFillProblem(label: String, pixels: List<Color>, min: Float = TEXT_CONTRAST_MIN): String? {
    if (pixels.isEmpty()) return null
    val fill = pixels.groupBy { it.quantized() }.values.maxBy { it.size }.first()
    val ink = pixels.maxBy { oklabDistance(it, fill) }
    if (oklabDistance(ink, fill) < INK_DISTANCE_MIN) return null
    val ratio = contrastRatio(ink, fill)
    return if (ratio < min) "$label: ink ${ink.hex()} on fill ${fill.hex()} is ${"%.2f".format(ratio)}:1, under $min" else null
}

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.textContrastProblems(min: Float = TEXT_CONTRAST_MIN): List<String> {
    val picture: PixelMap = onRoot().captureToImage().toPixelMap()
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
    return texts.mapNotNull { node ->
        val bounds = node.boundsInRoot
        val left = bounds.left.toInt().coerceIn(0, picture.width)
        val right = bounds.right.toInt().coerceIn(0, picture.width)
        val top = bounds.top.toInt().coerceIn(0, picture.height)
        val bottom = bounds.bottom.toInt().coerceIn(0, picture.height)
        if (right <= left || bottom <= top) return@mapNotNull null
        val pixels = (top until bottom).flatMap { y -> (left until right).map { x -> picture[x, y] } }
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
        textOnFillProblem("\"${text.take(24)}\" at ${bounds.left.toInt()},${bounds.top.toInt()}", pixels, min)
    }
}

private fun Color.quantized(): Int {
    val argb = (red * 255).toInt() shl 16 or ((green * 255).toInt() shl 8) or (blue * 255).toInt()
    return argb and (QUANT_MASK shl 16 or (QUANT_MASK shl 8) or QUANT_MASK)
}

private fun Color.hex(): String = "#%02x%02x%02x".format((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
