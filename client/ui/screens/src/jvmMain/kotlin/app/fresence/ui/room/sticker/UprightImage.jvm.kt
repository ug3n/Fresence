package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.compose.resources.decodeToImageBitmap

actual fun uprightImage(bytes: ByteArray): ImageBitmap = bytes.decodeToImageBitmap()
