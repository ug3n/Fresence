package app.fresence.ui.media.capture

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.exp
import kotlin.math.log10

private const val VOICE_FLOOR_DB = -50f
private const val VOICE_CEILING_DB = -18f
private const val VOICE_ATTACK_MS = 45f
private const val VOICE_RELEASE_MS = 250f
private const val NANOS_PER_MS = 1_000_000f

private const val RING_QUIET_ALPHA = 0.2f
private const val RING_LOUD_ALPHA = 0.7f
private val RingInner = 30.dp
private val RingSwell = 6.dp
private val RingThin = 1.5.dp
private val RingThick = 6.dp

internal fun loudness(peak: Float): Float =
    if (peak <= 0f) 0f else ((20f * log10(peak) - VOICE_FLOOR_DB) / (VOICE_CEILING_DB - VOICE_FLOOR_DB)).coerceIn(0f, 1f)

internal class VoiceEnvelope {
    var level by mutableFloatStateOf(0f)
        private set

    fun advance(target: Float, millis: Float): Float {
        val over = if (target > level) VOICE_ATTACK_MS else VOICE_RELEASE_MS
        level += (target - level) * (1f - exp(-millis / over))
        return level
    }
}

@Composable
internal fun rememberVoiceEnvelope(peak: Float, listening: Boolean): VoiceEnvelope {
    val envelope = remember { VoiceEnvelope() }
    val heard by rememberUpdatedState(loudness(peak))
    if (listening) {
        LaunchedEffect(envelope) {
            var last = withInfiniteAnimationFrameNanos { it }
            while (true) {
                withInfiniteAnimationFrameNanos { now ->
                    envelope.advance(heard, (now - last) / NANOS_PER_MS)
                    last = now
                }
            }
        }
    }
    return envelope
}

internal fun Modifier.voiceRing(envelope: VoiceEnvelope, color: Color, shown: () -> Float) = drawBehind {
    val visible = shown()
    if (visible <= 0f) return@drawBehind
    val level = envelope.level
    val width = lerp(RingThin, RingThick, level).toPx()
    val radius = RingInner.toPx() + width / 2 + RingSwell.toPx() * level
    drawCircle(color.copy(alpha = lerp(RING_QUIET_ALPHA, RING_LOUD_ALPHA, level) * visible), radius, style = Stroke(width))
}
