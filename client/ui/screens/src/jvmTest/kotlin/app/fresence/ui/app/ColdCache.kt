package app.fresence.ui.app

import app.fresence.ui.report.add
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

const val COLD_DECODE_FRAMES = 6L
const val NEVER_DECODED = -1L

// Holds each decode for a few frames of the test clock, so a picture missing from the memory cache arrives late as on a phone.
class FrameSlowDecoder(private val frames: StateFlow<Long>, private val holdFrames: Long, private val next: Decoder) : Decoder {
    override suspend fun decode(): DecodeResult? {
        if (holdFrames == NEVER_DECODED) awaitCancellation()
        val until = frames.value + holdFrames
        frames.first { it >= until }
        return next.decode()
    }

    class Factory(private val frames: StateFlow<Long>, private val holdFrames: Long, private val holdOf: (String) -> Long? = { null }) : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val (next, _) = imageLoader.components.newDecoder(result, options, imageLoader, startIndex = 1) ?: return null
            val hold = result.source.fileOrNull()?.name?.let(holdOf) ?: holdFrames
            return FrameSlowDecoder(frames, hold, next)
        }
    }
}

// A fresh app start with cleared storage: an empty memory cache, every image decoded `decodeFrames` frames after it is asked for,
// or after `holdOf(file name)` frames, NEVER_DECODED for one that never arrives.
// The test advances `frames` once per clock frame.
@OptIn(DelicateCoilApi::class)
class ColdCache(val decodeFrames: Long = COLD_DECODE_FRAMES, private val holdOf: (String) -> Long? = { null }) {
    val frames = MutableStateFlow(0L)

    fun install() {
        frames.value = 0L
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .components { add(FrameSlowDecoder.Factory(frames, decodeFrames, holdOf)) }
                .build()
        }
    }

    fun release() = SingletonImageLoader.reset()
}
