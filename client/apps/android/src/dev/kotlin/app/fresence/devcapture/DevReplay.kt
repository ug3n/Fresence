package app.fresence.devcapture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Display
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import app.fresence.FresenceApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.time.Duration

private const val KEYFRAME_INTERVAL_SECONDS = 1
private const val STATIC_REPEAT_US = 1_000_000L
private const val MS_PER_SECOND = 1000L
private const val CHANNEL_ID = "dev_replay"
private const val NOTIFICATION_ID = 7301
private const val EXTRA_RESULT_CODE = "result_code"
private const val EXTRA_RESULT_DATA = "result_data"
private const val DISPLAY_NAME = "fresence-replay"
private const val CLIP_PREFIX = "replay"
private const val CLIP_SUFFIX = ".mp4"

internal class ReplaySnapshot(val info: VideoInfo, private val clip: VideoClip?, private val format: MediaFormat?) {
    val duration: Duration? get() = clip?.duration

    fun mux(cacheDir: File): File? {
        val samples = clip?.samples
        val track = format
        if (samples == null || track == null) return null
        val file = File.createTempFile(CLIP_PREFIX, CLIP_SUFFIX, cacheDir)
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val index = muxer.addTrack(track)
        muxer.start()
        val first = samples.first().ptsUs
        val info = MediaCodec.BufferInfo()
        for (sample in samples) {
            info.set(0, sample.data.size, sample.ptsUs - first, if (sample.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            muxer.writeSampleData(index, ByteBuffer.wrap(sample.data), info)
        }
        muxer.stop()
        muxer.release()
        return file
    }
}

internal object DevReplay {
    private val ring = SampleRing()
    private val thread by lazy { HandlerThread("dev-replay").apply { start() } }
    private val phaseState = MutableStateFlow(ReplayPhase.IDLE)
    val phase: StateFlow<ReplayPhase> = phaseState.asStateFlow()

    @Volatile
    private var format: MediaFormat? = null

    @Volatile
    private var stoppedNs: Long? = null

    @Volatile
    private var plan: EncoderPlan? = null

    private var consent: ActivityResultLauncher<Intent>? = null
    private var projections: MediaProjectionManager? = null
    private var cleaned = false

    @Suppress("InvalidFragmentVersionForActivityResult")
    fun install(activity: ComponentActivity) {
        if (!cleaned) {
            cleaned = true
            activity.cacheDir.listFiles { file -> file.name.startsWith(CLIP_PREFIX) && file.name.endsWith(CLIP_SUFFIX) }?.forEach(File::delete)
        }
        projections = activity.getSystemService(MediaProjectionManager::class.java)
        consent = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != Activity.RESULT_OK || data == null) {
                phaseState.update { it.on(ReplayEvent.DENIED) }
                return@registerForActivityResult
            }
            phaseState.update { it.on(ReplayEvent.GRANTED) }
            activity.startForegroundService(
                Intent(activity, DevCaptureService::class.java).putExtra(EXTRA_RESULT_CODE, result.resultCode).putExtra(EXTRA_RESULT_DATA, data),
            )
        }
    }

    fun ask() {
        val launcher = consent ?: return
        val manager = projections ?: return
        if (phaseState.value != ReplayPhase.IDLE) return
        phaseState.update { it.on(ReplayEvent.ASK) }
        launcher.launch(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }

    fun snapshot(): ReplaySnapshot? {
        val phase = phaseState.value
        val size = plan
        return when (phase) {
            ReplayPhase.IDLE, ReplayPhase.ASKING -> null
            ReplayPhase.REFUSED -> ReplaySnapshot(VideoInfo(null, null, true, null, null, null), null, null)
            ReplayPhase.RECORDING, ReplayPhase.STOPPED -> {
                val clip = ring.clip()
                ReplaySnapshot(VideoInfo(clip?.startNs, stoppedNs, false, size?.width, size?.height, size?.frameRate), clip, format)
            }
        }
    }

    fun capture(projection: MediaProjection, app: FresenceApplication, onEnded: () -> Unit) {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = app.resources.displayMetrics
        val handler = Handler(thread.looper)
        val encoder = try {
            startEncoder(display, metrics.widthPixels, metrics.heightPixels, handler, app)
        } catch (e: Exception) {
            app.log.warn("dev_capture_encoder_failed", cause = e)
            projection.stop()
            phaseState.update { it.on(ReplayEvent.STOPPED) }
            onEnded()
            return
        }
        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stoppedNs = System.nanoTime()
                    phaseState.update { it.on(ReplayEvent.STOPPED) }
                    try {
                        encoder.codec.stop()
                    } catch (_: RuntimeException) {
                    }
                    encoder.codec.release()
                    onEnded()
                }
            },
            handler,
        )
        encoder.codec.start()
        handler.post(object : Runnable {
            override fun run() {
                if (stoppedNs != null) return
                try {
                    encoder.codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                } catch (_: RuntimeException) {
                }
                handler.postDelayed(this, KEYFRAME_INTERVAL_SECONDS * MS_PER_SECOND)
            }
        })
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
        projection.createVirtualDisplay(DISPLAY_NAME, encoder.plan.width, encoder.plan.height, metrics.densityDpi, flags, encoder.surface, null, handler)
    }

    private class Encoder(val codec: MediaCodec, val surface: Surface, val plan: EncoderPlan)

    private fun startEncoder(display: Display, width: Int, height: Int, handler: Handler, app: FresenceApplication): Encoder {
        val mode = display.mode
        val refresh = display.supportedModes
            .filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }
            .maxOf { it.refreshRate }
            .roundToInt()
        val limits = avcVideoCapabilities()
        val chosen = planEncoder(width, height, refresh) { w, h ->
            if (limits.isSizeSupported(w, h)) limits.getSupportedFrameRatesFor(w, h).upper.toInt() else 0
        }
        plan = chosen
        app.log.info(
            "dev_capture_encoder_planned",
            "width" to chosen.width,
            "height" to chosen.height,
            "frame_rate" to chosen.frameRate,
            "bitrate" to chosen.bitrate,
            "display_hz" to refresh,
        )
        val output = EncoderOutput(
            ring,
            onFormat = { format = it },
            onFailure = {
                app.log.warn("dev_capture_encoder_error", cause = it)
                stoppedNs = System.nanoTime()
                phaseState.update { phase -> phase.on(ReplayEvent.STOPPED) }
            },
        )
        val codec = try {
            configured(chosen, handler, output, high = true)
        } catch (e: Exception) {
            app.log.warn("dev_capture_high_profile_refused", cause = e)
            configured(chosen, handler, output, high = false)
        }
        return Encoder(codec, codec.createInputSurface(), chosen)
    }

    private fun configured(plan: EncoderPlan, handler: Handler, output: EncoderOutput, high: Boolean): MediaCodec {
        val codec = openAvcEncoder()
        try {
            codec.setCallback(output, handler)
            codec.configure(encoderFormat(plan, high), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        return codec
    }

    private fun encoderFormat(plan: EncoderPlan, high: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, plan.width, plan.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, plan.bitrate)
        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        setInteger(MediaFormat.KEY_FRAME_RATE, plan.frameRate)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_INTERVAL_SECONDS)
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, STATIC_REPEAT_US)
        if (high) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
    }
}

private class EncoderOutput(
    private val ring: SampleRing,
    private val onFormat: (MediaFormat) -> Unit,
    private val onFailure: (MediaCodec.CodecException) -> Unit,
) : MediaCodec.Callback() {
    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

    override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = onFormat(format)

    override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) = onFailure(e)

    override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        val buffer = codec.getOutputBuffer(index)
        if (buffer != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
            buffer.position(info.offset).limit(info.offset + info.size)
            val data = ByteArray(info.size).also(buffer::get)
            ring.add(VideoSample(info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, data))
        }
        codec.releaseOutputBuffer(index, false)
    }
}

internal class DevCaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        if (intent == null || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Screen capture for reports", NotificationManager.IMPORTANCE_MIN),
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Screen capture for reports")
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, 0), data)
        if (projection == null) stopSelf() else DevReplay.capture(projection, application as FresenceApplication) { stopSelf() }
        return START_NOT_STICKY
    }
}
