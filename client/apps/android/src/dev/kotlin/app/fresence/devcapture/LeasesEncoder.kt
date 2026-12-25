package app.fresence.devcapture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat

internal fun openAvcEncoder(): MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)

internal fun avcVideoCapabilities(): MediaCodecInfo.VideoCapabilities {
    val probe = openAvcEncoder()
    try {
        return checkNotNull(probe.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities)
    } finally {
        probe.release()
    }
}
