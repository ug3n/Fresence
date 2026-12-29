package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.onboarding.sample.DecodeDispatchers
import app.fresence.uikit.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File

internal actual val deviceShots: ShotFiles = object : ShotFiles {
    override suspend fun picture(file: String): ImageBitmap? = attempt {
        withContext(DecodeDispatchers.decode) { File(file).readBytes().decodeToImageBitmap() }
    }.getOrNull()

    override suspend fun delete(file: String) {
        withContext(Dispatchers.IO) { File(file).delete() }
    }
}
