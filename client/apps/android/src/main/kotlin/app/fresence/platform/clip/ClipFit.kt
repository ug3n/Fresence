package app.fresence.platform.clip

import app.fresence.client.runtime.Logger
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.room.clip.CLIP_VIDEO_BITRATE
import app.fresence.ui.room.clip.encodeToFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

private val WholeClip = ClipCut(Duration.ZERO, Duration.INFINITE)

internal fun interface ClipEncoder {
    suspend fun encode(source: File, target: File, cut: ClipCut, bitrate: Int)
}

internal suspend fun fitClip(recorded: File, cut: ClipCut?, newTarget: () -> File, encoder: ClipEncoder, log: Logger): File? {
    var current = recorded
    var attempted = CLIP_VIDEO_BITRATE
    var passes = 0

    suspend fun encodePass(bitrate: Int) {
        attempted = bitrate
        val passCut = (if (passes++ == 0) cut else WholeClip) ?: return
        val target = newTarget()
        try {
            encoder.encode(current, target, passCut, bitrate)
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        if (current != recorded) current.delete()
        current = target
    }

    fun discard() {
        if (current != recorded) current.delete()
    }

    return try {
        encodeToFit(
            encode = { bitrate, _ -> encodePass(bitrate) },
            sizeOf = { withContext(Dispatchers.IO) { current.length() } },
            onRefit = { bytes, bitrate -> log.debug("clip_reencoded_to_fit", "bytes" to bytes, "bitrate" to bitrate) },
        )
        current
    } catch (e: CancellationException) {
        discard()
        throw e
    } catch (e: Exception) {
        log.warn("clip_trim_failed", "bitrate" to attempted, cause = e)
        discard()
        null
    }
}
