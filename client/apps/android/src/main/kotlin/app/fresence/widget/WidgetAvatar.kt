package app.fresence.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import fresence.content.v1.TileShape
import kotlin.math.roundToInt

internal fun widgetAvatar(bytes: ByteArray, size: Int, shape: TileShape = TileShape.TILE_SHAPE_CIRCLE, alpha: Float = 1f): Bitmap? {
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    return try {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val source = avatarSourceRect(decoded.width, decoded.height)
        val scale = size / source.width
        val shader = BitmapShader(decoded, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(-source.left * scale, -source.top * scale)
            },
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
            this.alpha = (alpha * 255).roundToInt()
        }
        Canvas(bitmap).drawPath(shape.path(RectF(0f, 0f, size.toFloat(), size.toFloat())), paint)
        bitmap
    } finally {
        decoded.recycle()
    }
}
