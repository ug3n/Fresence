package app.fresence.card.sky

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal actual fun argbBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

internal actual suspend fun bakeSpriteAside(key: SpriteKey): ImageBitmap = bakeSprite(key)

internal actual fun ImageBitmap.frozen(): ImageBitmap = this
