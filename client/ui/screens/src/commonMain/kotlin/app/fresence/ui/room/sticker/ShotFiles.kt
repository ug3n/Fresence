package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap

internal interface ShotFiles {
    suspend fun picture(file: String): ImageBitmap?

    suspend fun delete(file: String)
}

internal expect val deviceShots: ShotFiles
