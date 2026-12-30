package app.fresence.ui.room.sticker

import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

// BitmapFactory, which decodeToImageBitmap uses here, leaves the EXIF orientation of a camera's JPEG unapplied.
actual fun uprightImage(bytes: ByteArray): ImageBitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
}.asImageBitmap()
