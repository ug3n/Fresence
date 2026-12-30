package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap

interface ShotFiles {
    suspend fun picture(file: String): ImageBitmap?

    suspend fun delete(file: String)
}

internal expect val deviceShots: ShotFiles

/** Turned the way the picture was taken, whether its pixels are or only its EXIF says so. */
expect fun uprightImage(bytes: ByteArray): ImageBitmap
