package app.fresence.platform.clip

import android.media.MediaCodecList
import androidx.media3.common.MimeTypes
import app.fresence.client.runtime.Logger
import app.fresence.ui.room.clip.CLIP_LONG_SIDE
import app.fresence.ui.room.clip.CLIP_MAX_FPS
import java.util.concurrent.atomic.AtomicBoolean

internal data class VideoEncoder(val name: String, val mime: String, val hardware: Boolean, val fitsClip: Boolean)

internal data class ClipCodec(val mime: String, val encoder: String?)

// Software HEVC cannot keep up with the camera on a mid-range phone, so only a hardware one is chosen.
internal fun chooseClipCodec(encoders: List<VideoEncoder>): ClipCodec {
    val hevc = encoders.firstOrNull { it.mime == MimeTypes.VIDEO_H265 && it.hardware && it.fitsClip }
    if (hevc != null) return ClipCodec(MimeTypes.VIDEO_H265, hevc.name)
    return ClipCodec(MimeTypes.VIDEO_H264, encoders.firstOrNull { it.mime == MimeTypes.VIDEO_H264 && it.fitsClip }?.name)
}

private fun deviceVideoEncoders(): List<VideoEncoder> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
    .filter { it.isEncoder }
    .flatMap { info ->
        info.supportedTypes.filter { it == MimeTypes.VIDEO_H265 || it == MimeTypes.VIDEO_H264 }.map { mime ->
            val video = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
            val fits = video?.areSizeAndRateSupported(CLIP_LONG_SIDE, CLIP_LONG_SIDE, CLIP_MAX_FPS.toDouble()) == true
            VideoEncoder(info.name, mime, info.isHardwareAccelerated, fits)
        }
    }

private val deviceClipCodec by lazy { chooseClipCodec(deviceVideoEncoders()) }
private val clipCodecLogged = AtomicBoolean()

fun clipVideoMime(log: Logger): String {
    val codec = deviceClipCodec
    if (clipCodecLogged.compareAndSet(false, true)) log.info("clip_codec_chosen", "mime" to codec.mime, "encoder" to codec.encoder)
    return codec.mime
}
