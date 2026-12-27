package app.fresence.card.media.dust

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode

internal actual fun texturedMesh(image: ImageBitmap): TexturedMesh {
    val paint = Paint().apply { shader = Image.makeFromBitmap(image.asSkiaBitmap()).makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP) }
    return TexturedMesh { positions, uvs, colors, vertexCount ->
        val floats = vertexCount * 2
        skiaCanvas.drawVertices(VertexMode.TRIANGLES, positions.copyOf(floats), colors.copyOf(vertexCount), uvs.copyOf(floats), null, BlendMode.MODULATE, paint)
    }
}

@Composable
internal actual fun rememberDustRenderer(warm: Boolean): DustRenderer? = null
