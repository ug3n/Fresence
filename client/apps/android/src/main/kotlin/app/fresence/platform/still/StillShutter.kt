package app.fresence.platform.still

import app.fresence.client.runtime.Logger
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal class StillShutter(private val newFile: () -> File, private val log: Logger) {
    suspend fun shoot(take: suspend (File) -> Unit): StillShot? = try {
        keptOrDeleted(newFile(), take)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("still_capture_failed", cause = e)
        null
    }

    private suspend fun keptOrDeleted(file: File, take: suspend (File) -> Unit): StillShot = try {
        // CameraX cannot abort a shot and writes the file after a cancelled wait, so the delete has to come after it.
        withContext(NonCancellable) { take(file) }
        currentCoroutineContext().ensureActive()
        StillShot(file.path)
    } catch (e: Exception) {
        file.delete()
        throw e
    }
}
