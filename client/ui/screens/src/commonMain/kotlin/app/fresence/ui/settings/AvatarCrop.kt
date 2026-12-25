package app.fresence.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import app.fresence.model.CropRect
import kotlin.math.roundToInt

data class CropTransform(val offset: Offset, val scale: Float)

fun IntSize.turned(quarterTurns: Int): IntSize = if (quarterTurns % 2 == 0) this else IntSize(height, width)

fun clampCrop(
    imageSize: IntSize,
    viewport: Float,
    offset: Offset = Offset.Zero,
    scale: Float = viewport / minOf(imageSize.width, imageSize.height),
): CropTransform {
    require(imageSize.width > 0 && imageSize.height > 0)
    require(viewport.isFinite() && viewport > 0f && scale.isFinite())
    require(offset.x.isFinite() && offset.y.isFinite())
    val cover = viewport / minOf(imageSize.width, imageSize.height)
    val zoom = scale.coerceAtLeast(cover)
    val reachX = ((imageSize.width * zoom - viewport) / 2f).coerceAtLeast(0f)
    val reachY = ((imageSize.height * zoom - viewport) / 2f).coerceAtLeast(0f)
    return CropTransform(Offset(offset.x.coerceIn(-reachX, reachX), offset.y.coerceIn(-reachY, reachY)), zoom)
}

fun cropRect(imageSize: IntSize, viewport: Float, offset: Offset, scale: Float, previewToSourceScale: Float): CropRect {
    require(previewToSourceScale.isFinite() && previewToSourceScale > 0f)
    val crop = clampCrop(imageSize, viewport, offset, scale)
    val sourceWidth = (imageSize.width * previewToSourceScale).roundToInt().coerceAtLeast(1)
    val sourceHeight = (imageSize.height * previewToSourceScale).roundToInt().coerceAtLeast(1)
    val size = (viewport / crop.scale * previewToSourceScale).roundToInt().coerceIn(1, minOf(sourceWidth, sourceHeight))
    val left = ((imageSize.width / 2f - (viewport / 2f + crop.offset.x) / crop.scale) * previewToSourceScale).roundToInt()
    val top = ((imageSize.height / 2f - (viewport / 2f + crop.offset.y) / crop.scale) * previewToSourceScale).roundToInt()
    return CropRect(left.coerceIn(0, sourceWidth - size), top.coerceIn(0, sourceHeight - size), size)
}

internal fun transformCrop(imageSize: IntSize, viewport: Float, crop: CropTransform, centroid: Offset, pan: Offset, zoom: Float): CropTransform {
    val scale = clampCrop(imageSize, viewport, scale = crop.scale * zoom).scale
    val offset = centroid + (crop.offset - centroid) * (scale / crop.scale) + pan
    return clampCrop(imageSize, viewport, offset, scale)
}
