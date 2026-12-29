package app.fresence.platform.clip

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.TextureView
import androidx.camera.view.PreviewView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

private const val COVER_DOWNSCALE = 4

internal fun PreviewView.coverFrame(): ImageBitmap? = shownFrame(COVER_DOWNSCALE)?.asImageBitmap()

// PreviewView.getBitmap reads the layer back at full size and redraws it on the CPU, tens of ms on the main thread;
// the child TextureView holds the raw frame, PreviewView sets its scale and mirror as view properties and the rotation fix as its transform.
internal fun PreviewView.shownFrame(downscale: Int = 1): Bitmap? {
    val texture = getChildAt(0) as? TextureView ?: return null
    val shownWidth = width / downscale
    val shownHeight = height / downscale
    if (!texture.isAvailable || shownWidth == 0 || shownHeight == 0) return null
    val raw = texture.getBitmap(texture.width / downscale, texture.height / downscale) ?: return null
    val shown = Bitmap.createBitmap(shownWidth, shownHeight, Bitmap.Config.ARGB_8888)
    Canvas(shown).apply {
        scale(1f / downscale, 1f / downscale)
        translate(texture.left.toFloat(), texture.top.toFloat())
        concat(texture.matrix)
        concat(texture.getTransform(null))
        drawBitmap(raw, null, RectF(0f, 0f, texture.width.toFloat(), texture.height.toFloat()), null)
    }
    return shown
}
