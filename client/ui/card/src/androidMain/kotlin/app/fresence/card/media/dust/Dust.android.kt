package app.fresence.card.media.dust

import android.graphics.BitmapShader
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import app.fresence.media.LocalLogWarn

internal actual fun texturedMesh(image: ImageBitmap): TexturedMesh {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(image.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
    }
    return TexturedMesh { positions, uvs, colors, vertexCount ->
        nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, vertexCount * 2, positions, 0, uvs, 0, colors, 0, null, 0, 0, paint)
    }
}

@Composable
internal actual fun rememberDustRenderer(warm: Boolean): DustRenderer? {
    if (!warm || DustGl.disabled) return null
    val logWarn = LocalLogWarn.current
    val gl = remember { DustGl(logWarn) }
    DisposableEffect(gl) { onDispose { gl.release() } }
    return gl
}
