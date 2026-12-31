package app.fresence.card.scene

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.ByteArrayOutputStream

internal actual fun ImageBitmap.png(): ByteArray = ByteArrayOutputStream().also {
    check(asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) { "the picture was not encoded" }
}.toByteArray()
