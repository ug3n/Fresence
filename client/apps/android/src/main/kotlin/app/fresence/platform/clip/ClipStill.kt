package app.fresence.platform.clip

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.Logger
import app.fresence.platform.still.StillCapture
import app.fresence.platform.still.StillShutter
import app.fresence.platform.still.newStillFile
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val FRAME_QUALITY = 95
private val ShotTimeout = 4.seconds

internal class ShotSource(val mirrored: Boolean, val shown: PreviewView?)

// The photo a clip session takes with its own camera, zoom and torch.
internal class ClipStill(private val context: Context, log: Logger) {
    private val capture = StillCapture()
    private val joining = StillJoining<CameraSelector>(log)
    private val shutter = StillShutter({ newStillFile(context) }, log)
    private val turns = ShotTurns()
    val useCase: ImageCapture get() = capture.useCase

    fun join(facing: CameraSelector, bind: (ImageCapture?) -> Camera): Camera = joining.open(facing) { joined ->
        bind(useCase.takeIf { joined })
    }

    suspend fun shoot(source: suspend () -> ShotSource?): StillShot? = turns.take {
        source()?.let { from ->
            shutter.shoot { file ->
                if (joining.joined) {
                    capture.take(file, ContextCompat.getDisplayOrDefault(context).rotation, from.mirrored)
                } else {
                    val frame = from.shown?.shownFrame() ?: throw IOException("no preview frame to keep")
                    withContext(CoreDispatchers.Default.io) { frame.writeTo(file) }
                }
            }
        }
    }

    suspend fun awaitShots() = turns.await(ShotTimeout)
}

private fun Bitmap.writeTo(file: File) = file.outputStream().use {
    if (!compress(Bitmap.CompressFormat.JPEG, FRAME_QUALITY, it)) throw IOException("the preview frame was not encoded")
}

// A camera that refuses a photo beside the preview and the recording opens without it and is not asked again.
internal class StillJoining<K : Any>(private val log: Logger) {
    private val refused = mutableSetOf<K>()
    var joined = false
        private set

    fun <C> open(key: K, bind: (joined: Boolean) -> C): C {
        joined = false
        if (key in refused) return bind(false)
        return try {
            bind(true).also { joined = true }
        } catch (e: IllegalArgumentException) {
            bind(false).also {
                refused += key
                log.warn("clip_still_refused", "camera" to key, cause = e)
            }
        }
    }
}

// Unbinding a camera aborts its shot, so a flip and the release let it end, but a shot that never ends must not keep the camera.
internal class ShotTurns {
    private val mutex = Mutex()

    suspend fun <T> take(shot: suspend () -> T): T = mutex.withLock { shot() }

    suspend fun await(limit: Duration) {
        withTimeoutOrNull(limit) { mutex.withLock {} }
    }
}
