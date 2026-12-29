package app.fresence.ui.room.sticker

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class TakenShot(val file: String, val picture: ImageBitmap)

internal class ShotTaker(private val camera: StillCamera, private val session: StillSession, private val files: ShotFiles) {
    val ready: Boolean get() = session.ready

    suspend fun open(): Boolean = (camera.permitted || camera.requestPermission()) && session.use(camera.camera)

    suspend fun turnAround() {
        val other = if (camera.camera == ClipCamera.FRONT) ClipCamera.BACK else ClipCamera.FRONT
        if (session.use(other)) camera.camera = other
    }

    suspend fun take(): TakenShot? {
        var file: String? = null
        var taken: TakenShot? = null
        try {
            withContext(NonCancellable) { file = session.shoot()?.file }
            val shot = file ?: return null
            val picture = files.picture(shot)
            currentCoroutineContext().ensureActive()
            taken = picture?.let { TakenShot(shot, it) }
            return taken
        } finally {
            if (taken == null) file?.let { files.discard(it) }
        }
    }
}

internal suspend fun ShotFiles.discard(file: String) = withContext(NonCancellable) { delete(file) }
