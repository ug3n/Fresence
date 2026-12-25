package app.fresence.desktop.ffmpeg

import app.fresence.media.Lease
import app.fresence.media.Leases
import app.fresence.media.Live
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FFmpegFrameRecorder
import java.io.File
import org.jetbrains.skia.Image as SkiaImage

internal fun Leases.grabber(file: String, configure: FFmpegFrameGrabber.() -> Unit = {}): Lease<FFmpegFrameGrabber> {
    quietFfmpeg
    val lease = acquire(Live.Decoder, FFmpegFrameGrabber(file)) { it.close() }
    var started = false
    try {
        lease.value.apply(configure).start()
        started = true
    } finally {
        if (!started) lease.close()
    }
    return lease
}

internal fun Leases.recorder(target: File, width: Int, height: Int, audioChannels: Int): Lease<FFmpegFrameRecorder> =
    acquire(Live.Encoder, FFmpegFrameRecorder(target, width, height, audioChannels)) { it.close() }

internal fun Leases.image(encoded: ByteArray): Lease<SkiaImage> = acquire(Live.Image, SkiaImage.makeFromEncoded(encoded)) { it.close() }
