package app.fresence.ui.room.clip

import app.fresence.model.MAX_CLIP_BYTES
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val CLIP_VIDEO_BITRATE = 1_500_000
const val CLIP_AUDIO_BITRATE = 64_000
const val CLIP_LONG_SIDE = 720
const val CLIP_MAX_FPS = 30
private const val REENCODE_FILL = 0.85
private const val FIRST_PASS_SHARE = 0.85f

fun clipFits(bytes: Long): Boolean = bytes <= MAX_CLIP_BYTES

fun clipBitrateToFit(encodedBytes: Long, encodedAt: Int): Int = (encodedAt * REENCODE_FILL * MAX_CLIP_BYTES / encodedBytes).roundToInt().coerceAtMost(encodedAt)

suspend fun encodeToFit(
    encode: suspend (bitrate: Int, progress: (Float) -> Unit) -> Unit,
    sizeOf: suspend () -> Long,
    progress: (Float) -> Unit = {},
    fits: (Long) -> Boolean = ::clipFits,
    onRefit: (bytes: Long, bitrate: Int) -> Unit = { _, _ -> },
) {
    encode(CLIP_VIDEO_BITRATE) { progress(it * FIRST_PASS_SHARE) }
    val bytes = sizeOf()
    if (!fits(bytes)) {
        val bitrate = clipBitrateToFit(bytes, CLIP_VIDEO_BITRATE)
        onRefit(bytes, bitrate)
        encode(bitrate) { progress(FIRST_PASS_SHARE + it * (1 - FIRST_PASS_SHARE)) }
    }
    progress(1f)
}

fun clipSize(source: Pair<Int, Int>): Pair<Int, Int> {
    val (width, height) = source
    val scale = min(1.0, CLIP_LONG_SIDE.toDouble() / max(width, height))
    fun even(side: Int) = max(2, (side * scale / 2).roundToInt() * 2)
    return even(width) to even(height)
}
