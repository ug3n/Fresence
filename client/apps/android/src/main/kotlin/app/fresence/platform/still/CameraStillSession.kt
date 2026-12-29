package app.fresence.platform.still

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.client.runtime.Logger
import app.fresence.platform.clip.ClipBinding
import app.fresence.platform.clip.SQUARE
import app.fresence.platform.clip.selectorFor
import app.fresence.platform.newOutgoingFile
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillSession
import app.fresence.ui.platform.StillShot
import kotlinx.coroutines.CancellationException
import java.io.File

private const val STILL_PREFIX = "still-"
private const val STILL_SUFFIX = ".jpg"

internal fun newStillFile(context: Context): File = newOutgoingFile(context, STILL_PREFIX, STILL_SUFFIX)

internal class CameraStillSession(private val context: Context, private val screen: LifecycleOwner, private val log: Logger) : StillSession {
    private val preview = Preview.Builder().build()
    private val capture = StillCapture()
    private val shutter = StillShutter({ newStillFile(context) }, log)
    private var cameras: ProcessCameraProvider? = null
    private var view: PreviewView? = null
    private var closed = false
    private val binding = ClipBinding<CameraSelector, CameraSelector>(
        release = { cameras?.unbind(preview, capture.useCase) },
        renewRecorder = {},
    )
    private var streaming by mutableStateOf(false)
    override val ready: Boolean get() = streaming && !binding.switching

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        val owner = LocalLifecycleOwner.current
        AndroidView(
            factory = { viewContext ->
                PreviewView(viewContext).apply {
                    // Only the TextureView of this mode can be clipped to a shape and moved with it.
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    preview.setSurfaceProvider(surfaceProvider)
                    previewStreamState.observe(owner) {
                        streaming = it == PreviewView.StreamState.STREAMING
                        if (streaming) binding.streaming()
                    }
                    view = this
                }
            },
            onRelease = {
                it.previewStreamState.removeObservers(owner)
                if (view === it) {
                    preview.setSurfaceProvider(null)
                    view = null
                    streaming = false
                }
            },
            modifier = modifier,
        )
    }

    override suspend fun use(camera: ClipCamera): Boolean {
        try {
            val provider = cameras ?: ProcessCameraProvider.awaitInstance(context).also { cameras = it }
            if (closed) return false
            val selector = provider.selectorFor(camera)
            if (binding.camera != selector) binding.bind(selector, cover = {}) { open(provider, it) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The camera restored after a failed switch may never have left STREAMING, which is then not told again.
            if (binding.camera != null && view?.previewStreamState?.value == PreviewView.StreamState.STREAMING) binding.streaming()
            log.warn("still_camera_bind_failed", "camera" to camera, cause = e)
            return false
        }
    }

    private fun open(provider: ProcessCameraProvider, selector: CameraSelector): CameraSelector {
        val rotation = displayRotation()
        preview.targetRotation = rotation
        capture.useCase.targetRotation = rotation
        val group = UseCaseGroup.Builder()
            .setViewPort(ViewPort.Builder(SQUARE, rotation).build())
            .addUseCase(preview)
            .addUseCase(capture.useCase)
            .build()
        provider.bindToLifecycle(screen, selector, group)
        return selector
    }

    override suspend fun shoot(): StillShot? {
        val bound = binding.camera
        if (bound == null || !ready) return null
        return shutter.shoot { capture.take(it, displayRotation(), mirrored = bound == CameraSelector.DEFAULT_FRONT_CAMERA) }
    }

    fun close() {
        closed = true
        binding.unbind()
    }

    private fun displayRotation(): Int = ContextCompat.getDisplayOrDefault(context).rotation
}
