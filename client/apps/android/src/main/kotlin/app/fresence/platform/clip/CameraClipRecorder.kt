package app.fresence.platform.clip

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaMetadataRetriever
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.impl.CameraInfoInternal
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.AudioStats
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.RecordingStats
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.client.runtime.Logger
import app.fresence.media.Leases
import app.fresence.media.retriever
import app.fresence.media.useValue
import app.fresence.platform.newOutgoingFile
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipCapture
import app.fresence.ui.platform.ClipHeld
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.ClipSlot
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.room.clip.CLIP_AUDIO_BITRATE
import app.fresence.ui.room.clip.CLIP_VIDEO_BITRATE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

private const val CLIP_PREFIX = "clip"
private const val CLIP_SUFFIX = ".mp4"
private const val DEFAULT_ZOOM = 1f
internal val SQUARE = Rational(1, 1)
private val SwitchBlur = 24.dp

// Together under the limit a flip waits for a shot, so the shot is not cut off by it.
private val FirstFrameTimeout = 2.seconds
private val ExposureTimeout = 800.milliseconds

// The blur stays with the picture while it fades out: the preview streams again before the picture is gone.
private class Cover(val frame: ImageBitmap, val switched: Boolean)

// CameraX puts a keyframe every second, so frames this far apart need no decoding past their keyframe.
private val KEYFRAME_SPACING = 1.seconds

class CameraClipRecorder(private val context: Context, private val scope: CoroutineScope, private val log: Logger) : ClipRecorder {
    private val permissions = ClipPermissions(context)
    private val prefs = ClipPrefs(context)

    // Detached clips are finished while the next one records, and a phone has few hardware encoders.
    private val exports = Mutex()
    private val sessions = ClipSlot { CameraClipSession(context, exports, log) }

    fun attach(activity: ComponentActivity) = permissions.attach(activity)

    override var camera: ClipCamera by prefs::camera

    override var hints: ClipHints by prefs::hints

    override val permitted: Boolean get() = permissions.allGranted

    override val cameraPermitted: Boolean get() = permissions.cameraGranted

    override suspend fun requestPermissions(): Boolean = permissions.request()

    override suspend fun requestCamera(): Boolean = permissions.requestCamera()

    @Composable
    override fun rememberSession(): ClipSession {
        val owner = LocalLifecycleOwner.current
        val session = remember(owner) { sessions.forScreen() }
        DisposableEffect(session, owner) {
            session.attach(owner)
            onDispose { scope.launch(start = CoroutineStart.UNDISPATCHED) { session.leave() } }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP, owner) { scope.launch(start = CoroutineStart.UNDISPATCHED) { session.stop() } }
        return session
    }

    override fun release() = sessions.release(scope)
}

private fun clipLength(path: String): Duration? = try {
    Leases.retriever().useValue { retriever ->
        retriever.setDataSource(path)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.milliseconds
    }
} catch (_: RuntimeException) {
    null
}

private val ClipCamera.selector: CameraSelector
    get() = when (this) {
        ClipCamera.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
        ClipCamera.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
    }

internal fun ProcessCameraProvider.selectorFor(camera: ClipCamera): CameraSelector =
    listOf(camera, ClipCamera.entries.first { it != camera }).map { it.selector }.first { hasCamera(it) }

private fun ProcessCameraProvider.describe(camera: ClipCamera): Array<Pair<String, Any?>> = runCatching {
    val info = getCameraInfo(selectorFor(camera))
    val video = Recorder.getVideoCapabilities(info)
    val fields = arrayOf(
        "camera_id" to info.cameraId,
        "hardware_level" to info.cameraCharacteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL),
        "video_sizes" to video.getSupportedQualities(DynamicRange.SDR).map { video.getResolution(it, DynamicRange.SDR) },
        "preview_stabilization" to Preview.getPreviewCapabilities(info).isStabilizationSupported,
        "video_stabilization" to video.isStabilizationSupported,
    )
    fields
}.getOrDefault(emptyArray())

// CameraX takes an explicit `false` of the preview or of the video as off for both, so neither is ever set to it.
// CameraX 1.7.0 replaces the deprecated extender's capture callback only on SessionConfig, not on a use case of a group.
@Suppress("DEPRECATION")
private fun clipPreview(steady: Boolean, results: CameraCaptureSession.CaptureCallback): Preview = Preview.Builder().apply {
    if (steady) setPreviewStabilizationEnabled(true)
    Camera2Interop.Extender(this).setSessionCaptureCallback(results)
}.build()

// No setVideoStabilizationEnabled: it narrows every stream of the session, the photo more than the viewfinder on some
// phones, and switched on for a recording only it zooms the viewfinder in as the recording starts.
internal fun clipVideoCapture(mime: String): VideoCapture<Recorder> = VideoCapture.Builder(
    Recorder.Builder()
        .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)))
        .setVideoMimeType(mime)
        .setAspectRatio(AspectRatio.RATIO_4_3)
        .setTargetVideoEncodingBitRate(CLIP_VIDEO_BITRATE)
        .setTargetAudioChannelCount(1)
        .setTargetAudioEncodingBitRate(CLIP_AUDIO_BITRATE)
        .build(),
).setMirrorMode(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY).build()

// CameraX 1.7.0 squeezes a refused combination into one shared stream, where the video of a persistent recording never
// comes back after a camera switch: its surface is already closed.
@SuppressLint("RestrictedApi")
private fun CameraInfo.requireOwnStreams(vararg useCases: UseCase) {
    if (cameraId in withOwnStreams) return
    require((this as CameraInfoInternal).isUseCaseCombinationSupported(useCases.toList())) { "the camera has no stream for each use case" }
    withOwnStreams += cameraId
}

private val withOwnStreams = mutableSetOf<String>()

private val hearing = setOf(AudioStats.AUDIO_STATE_ACTIVE, AudioStats.AUDIO_STATE_MUTED)

// CameraX closes the camera on its owner's ON_STOP, ahead of observers added before the first bind, and a persistent
// recording stopped after that may never finalize: the camera is not bound to the screen, only the session releases it.
private object ClipCameraOwner : LifecycleOwner {
    override val lifecycle: Lifecycle by lazy { LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED } }
}

private class CameraClipSession(private val context: Context, private val exports: Mutex, private val log: Logger) :
    ClipSession,
    ClipHeld {
    private var screen: LifecycleOwner? = null
    private val mutex = Mutex()
    private var part: Part? = null
    private var take = newTake()

    // CameraX may never finalize a recording whose camera is unbound first.
    private val detached = mutableListOf<Part>()
    private val exposure: SettledExposure = SettledExposure { ContextCompat.getMainExecutor(context).execute { binding.exposed() } }
    private var preview = clipPreview(steady = false, exposure)
    private var previewSteady = false
    private var video: VideoCapture<Recorder>? = null
    private var cameras: ProcessCameraProvider? = null
    private val still = ClipStill(context, log)
    private val centered = CenteredRecording(ContextCompat.getMainExecutor(context), log)

    // CameraX 1.7.0: a Recorder that recorded once and is unbound before it takes the next camera's surface can leave the
    // next recording pending with no error, so only a running recording keeps its Recorder (fixed in 1.8.0-alpha01).
    private val binding = ClipBinding<CameraSelector, Camera>(
        release = { cameras?.unbind(*listOfNotNull(preview, video, still.useCase).toTypedArray()) },
        renewRecorder = { video = cameras?.let { clipVideoCapture(clipVideoMime(log)) } },
    )
    override var zoomRatio by mutableFloatStateOf(DEFAULT_ZOOM)
        private set
    override var minZoom by mutableFloatStateOf(DEFAULT_ZOOM)
        private set
    override var maxZoom by mutableFloatStateOf(DEFAULT_ZOOM)
        private set
    private var flashUnit by mutableStateOf<Boolean?>(null)
    private var torchOn by mutableStateOf(false)
    private var muted = false
    override val torch: Boolean? get() = flashUnit?.let { torchOn }
    override var level by mutableStateOf<Float?>(null)
        private set
    override var micBlocked by mutableStateOf(false)
        private set
    override var capture by mutableStateOf<ClipCapture>(ClipCapture.Idle)
        private set
    private var view: PreviewView? = null
    private var cover by mutableStateOf<Cover?>(null)
    override val holdsTake: Boolean get() = part != null || !take.isEmpty || mutex.isLocked

    private fun newTarget(): File = newOutgoingFile(context, CLIP_PREFIX, CLIP_SUFFIX)

    private fun newTake() = Take(
        ClipParts(
            newTarget = ::newTarget,
            joiner = { files, target ->
                exports.withLock { joinClips(context, files, target, CLIP_VIDEO_BITRATE, clipVideoMime(log)) }.map { it.microseconds }
            },
            lengthOf = { withContext(Dispatchers.IO) { clipLength(it.path) } },
            log = log,
        ),
    ) { recorded, cut -> fitClip(recorded, cut, ::newTarget, ::encode, log) }

    private suspend fun encode(source: File, target: File, cut: ClipCut, bitrate: Int) =
        exports.withLock { trimClip(context, source, target, cut, bitrate, clipVideoMime(log)) }

    fun attach(owner: LifecycleOwner) {
        screen = owner
    }

    suspend fun leave() {
        screen = null
        stop()
    }

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        val owner = LocalLifecycleOwner.current
        val reveal = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        var streamed by remember { mutableStateOf(false) }
        val seen by animateFloatAsState(if (streamed) 1f else 0f, reveal)
        Box(modifier) {
            AndroidView(
                factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        // SurfaceView, the default PERFORMANCE mode, ignores the Compose circle clip; TextureView respects it.
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        preview.setSurfaceProvider(surfaceProvider)
                        previewStreamState.observe(owner) {
                            if (it == PreviewView.StreamState.STREAMING) {
                                streamed = true
                                cover = null
                                binding.streaming()
                            }
                        }
                        view = this
                    }
                },
                onRelease = {
                    it.previewStreamState.removeObservers(owner)
                    if (view == it) {
                        preview.setSurfaceProvider(null)
                        view = null
                    }
                },
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = seen },
            )
            AnimatedContent(cover, Modifier.fillMaxSize(), transitionSpec = { EnterTransition.None togetherWith fadeOut(reveal) using null }) { left ->
                if (left != null) Image(left.frame, null, Modifier.fillMaxSize().then(if (left.switched) Modifier.blur(SwitchBlur) else Modifier))
            }
        }
    }

    override suspend fun use(camera: ClipCamera): ClipOutcome = mutex.withLock {
        try {
            val provider = cameras ?: ProcessCameraProvider.awaitInstance(context).also { cameras = it }
            awaitDetached()
            still.awaitShots()
            if (screen?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true) return@withLock ClipOutcome.FAILED
            val selector = provider.selectorFor(camera)
            centered.open()
            val running = part
            running?.switchCamera()
            binding.bind(selector, cover = ::coverSwitch, recording = running != null) { facing ->
                val info = provider.getCameraInfo(facing)
                val video = checkNotNull(video)
                val rotation = ContextCompat.getDisplayOrDefault(context).rotation
                video.targetRotation = rotation
                still.join(facing) { photo ->
                    steadyPreview(photo == null && Preview.getPreviewCapabilities(info).isStabilizationSupported)
                    preview.targetRotation = rotation
                    if (photo != null) info.requireOwnStreams(preview, video, photo)
                    val group = UseCaseGroup.Builder()
                        .setViewPort(ViewPort.Builder(SQUARE, rotation).build())
                        .addUseCase(preview)
                        .addUseCase(video)
                        .addEffect(centered)
                    photo?.let(group::addUseCase)
                    provider.bindToLifecycle(ClipCameraOwner, facing, group.build())
                }.also(::adopt)
            }
            video?.resolutionInfo?.let { log.info("clip_camera_bound", "camera" to camera, "size" to it.resolution, "crop" to it.cropRect) }
            ClipOutcome.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (binding.camera == null) {
                cover = null
                part?.cameraLost()
            }
            log.warn("clip_camera_bind_failed", "camera" to camera, *cameras?.describe(camera).orEmpty(), cause = e)
            ClipOutcome.FAILED
        }
    }

    private fun coverSwitch() {
        cover = (shownFrame() ?: cover?.frame)?.let { Cover(it, switched = true) }
    }

    // The photo has no guaranteed streams beside a stabilized preview, so only a camera bound without it gets one.
    private fun steadyPreview(steady: Boolean) {
        if (steady == previewSteady) return
        preview.setSurfaceProvider(null)
        preview = clipPreview(steady, exposure)
        previewSteady = steady
        view?.let { preview.setSurfaceProvider(it.surfaceProvider) }
    }

    // The front camera has no torch: the overlay lights the screen instead, so only the back one goes to CameraX.
    private fun adopt(camera: Camera) {
        val info = camera.cameraInfo
        val zoom = info.zoomState.value
        minZoom = zoom?.minZoomRatio ?: DEFAULT_ZOOM
        maxZoom = zoom?.maxZoomRatio ?: DEFAULT_ZOOM
        zoomRatio = DEFAULT_ZOOM
        val front = info.lensFacing == CameraSelector.LENS_FACING_FRONT
        flashUnit = front || info.hasFlashUnit()
        if (!front && info.hasFlashUnit() && torchOn) camera.cameraControl.enableTorch(true)
    }

    override fun torch(on: Boolean) {
        if (flashUnit != true) return
        torchOn = on
        val camera = binding.camera ?: return
        if (camera.cameraInfo.lensFacing != CameraSelector.LENS_FACING_FRONT) camera.cameraControl.enableTorch(on)
    }

    override fun zoom(scale: Float) = zoomTo(zoomRatio * scale)

    override fun zoomTo(ratio: Float) {
        val camera = binding.camera ?: return
        val range = camera.cameraInfo.zoomState.value ?: return
        zoomRatio = ratio.coerceIn(range.minZoomRatio, range.maxZoomRatio)
        camera.cameraControl.setZoomRatio(zoomRatio)
    }

    override fun mute(on: Boolean) {
        muted = on
        part?.mute(on)
    }

    override fun focus(fraction: Offset) {
        val camera = binding.camera ?: return
        val finder = view ?: return
        val point = finder.meteringPointFactory.createPoint(fraction.x * finder.width, fraction.y * finder.height)
        camera.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
    }

    @SuppressLint("MissingPermission")
    override suspend fun start(): ClipOutcome = mutex.withLock {
        val video = video
        if (screen == null || binding.camera == null || video == null) return@withLock ClipOutcome.FAILED
        if (part != null) return@withLock ClipOutcome.DONE
        capture = ClipCapture.Starting
        val next = Part(newTarget(), log)
        val into = take
        try {
            val recording = video.output.prepareRecording(context, FileOutputOptions.Builder(next.file).build())
                .withAudioEnabled(muted)
                .asPersistentRecording()
                .start(ContextCompat.getMainExecutor(context)) { event -> onEvent(next, into, event) }
            next.recording = recording
            next.mute = recording::mute
        } catch (e: Exception) {
            log.warn("clip_recording_start_failed", cause = e)
            next.file.delete()
            capture = ClipCapture.Idle
            return@withLock ClipOutcome.FAILED
        }
        part = next
        ClipOutcome.DONE
    }

    private fun onEvent(source: Part, into: Take, event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Status -> {
                if (event.recordingStats.numBytesRecorded > 0) into.coverWith(::shownFrame)
                onStatus(source, event.recordingStats)
            }

            is VideoRecordEvent.Finalize -> {
                source.finalized(PartEnd(event.error, event.recordingStats.recordedDurationNanos.nanoseconds, event.cause))
                if (part === source) capture = ClipCapture.Failed
            }
        }
    }

    private fun onStatus(source: Part, stats: RecordingStats) {
        val nanos = stats.recordedDurationNanos
        source.status(stats.numBytesRecorded, nanos, streaming = view == null || !binding.switching)
        if (part !== source) return
        level = stats.audioStats.audioAmplitude.toFloat().coerceIn(0f, 1f)
        val blocked = stats.audioStats.audioState !in hearing
        if (blocked != micBlocked) log.info("clip_mic_state_changed", "audio_state" to stats.audioStats.audioState)
        micBlocked = blocked
        if (capture != ClipCapture.Failed && stats.numBytesRecorded > 0) capture = ClipCapture.Recording(take.length + nanos.nanoseconds)
    }

    override suspend fun stop() = mutex.withLock { idle() }

    override suspend fun pause(): ClipResult<ClipTake> = mutex.withLock {
        idle()
        take.whole()
    }

    override suspend fun detach(): DetachedClip? = mutex.withLock {
        val last = takePart()
        if (last == null && take.isEmpty) return@withLock null
        withContext(NonCancellable) { last?.close() }
        detached.removeAll(Part::isEnded)
        last?.let(detached::add)
        quiet()
        DetachedTake(last, take).also { take = newTake() }
    }

    override fun shownFrame(): ImageBitmap? = view?.takeIf {
        binding.camera != null && binding.framed && !binding.switching && it.previewStreamState.value == PreviewView.StreamState.STREAMING
    }?.coverFrame()

    // Outside the session's mutex: the next clip starts while a shot is still being written.
    override suspend fun shoot(framed: () -> Unit): StillShot? = still.shoot {
        // Waits inside the shot, so a flip or stop ordered meanwhile finds it under way.
        if (!binding.firstFrame(FirstFrameTimeout)) {
            log.warn("clip_still_without_first_frame")
        } else if (!binding.exposureSettled(ExposureTimeout)) {
            log.warn("clip_still_unsettled_exposure")
        }
        binding.camera?.let { camera ->
            framed()
            ShotSource(
                mirrored = camera.cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT,
                shown = view.takeUnless { binding.switching },
            )
        }
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> =
        retrievedFrames(times, side, KEYFRAME_SPACING) { setDataSource(file) }

    override suspend fun finish(cut: ClipCut?): ClipResult<String> = mutex.withLock {
        closePart()
        capture = ClipCapture.Idle
        take.finish(cut).also { if (it is ClipResult.Done) cover = null }
    }

    override suspend fun delivered() = mutex.withLock { take.delivered() }

    override suspend fun discard() = mutex.withLock {
        takePart()?.let {
            it.stop()
            it.file.delete()
        }
        cover = null
        torchOn = false
        take.discard()
        capture = ClipCapture.Idle
    }

    private suspend fun idle() {
        try {
            closePart()
            awaitDetached()
            still.awaitShots()
            shownFrame()?.let { cover = Cover(it, switched = false) }
        } finally {
            binding.unbind()
            centered.release()
        }
        quiet()
    }

    private fun quiet() {
        level = 0f
        micBlocked = false
        capture = ClipCapture.Idle
    }

    private suspend fun awaitDetached() = withContext(NonCancellable) {
        detached.forEach { it.ended() }
        detached.clear()
    }

    private fun takePart(): Part? = part.also { part = null }

    private suspend fun closePart() = withContext(NonCancellable) {
        takePart()?.let { take.close(it) }
    }
}
