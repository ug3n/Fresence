package app.fresence.ui.media.capture

import kotlinx.coroutines.withContext
import java.io.File

internal actual suspend fun deleteShotFile(path: String) {
    withContext(ShotFileDispatchers.io) { File(path).delete() }
}
