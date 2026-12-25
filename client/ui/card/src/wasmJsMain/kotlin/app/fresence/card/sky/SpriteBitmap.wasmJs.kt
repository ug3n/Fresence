package app.fresence.card.sky

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.await
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import kotlin.js.Promise
import kotlin.time.Duration.Companion.milliseconds

private val BakeShare = 4.milliseconds

// Every dispatcher of a browser runs on the page's only thread, and yield() stays in the same task. Safari has no idle callback.
private fun idle(): Promise<JsBoolean> = js(
    """new Promise(resolve => window.requestIdleCallback
        ? requestIdleCallback(() => resolve(true), { timeout: 50 })
        : setTimeout(() => resolve(true), 1))""",
)

internal actual suspend fun bakeSpriteAside(key: SpriteKey): ImageBitmap = bakeSpriteInTurns(key, BakeShare) { idle().await<JsBoolean>() }

internal actual fun argbBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val bytes = ByteArray(pixels.size * 4)
    pixels.forEachIndexed { i, c ->
        bytes[i * 4] = c.toByte()
        bytes[i * 4 + 1] = (c shr 8).toByte()
        bytes[i * 4 + 2] = (c shr 16).toByte()
        bytes[i * 4 + 3] = (c ushr 24).toByte()
    }
    val bitmap = Bitmap()
    bitmap.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL))
    bitmap.installPixels(bytes)
    return Image.makeFromBitmap(bitmap).toComposeImageBitmap()
}

internal actual fun ImageBitmap.frozen(): ImageBitmap = apply { asSkiaBitmap().setImmutable() }
