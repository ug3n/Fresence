package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap

internal actual val deviceShots: ShotFiles = object : ShotFiles {
    override suspend fun picture(file: String): ImageBitmap? = null

    override suspend fun delete(file: String) = Unit
}
