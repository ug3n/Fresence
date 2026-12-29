package app.fresence.platform.still

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.client.runtime.Logger
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession

// The permission flow and the camera choice are the ones of clips, so the two cannot disagree.
class CameraStillCamera internal constructor(private val clips: ClipRecorder, private val open: (LifecycleOwner) -> CameraStillSession) : StillCamera {
    constructor(context: Context, clips: ClipRecorder, log: Logger) : this(clips, { CameraStillSession(context, it, log) })

    override val permitted: Boolean get() = clips.cameraPermitted

    override var camera: ClipCamera by clips::camera

    override suspend fun requestPermission(): Boolean = clips.requestCamera()

    @Composable
    override fun rememberSession(): StillSession {
        val owner = LocalLifecycleOwner.current
        val session = remember(owner) { open(owner) }
        DisposableEffect(session) { onDispose { session.close() } }
        return session
    }
}
