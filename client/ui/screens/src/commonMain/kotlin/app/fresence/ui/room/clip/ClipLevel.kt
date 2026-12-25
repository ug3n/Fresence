package app.fresence.ui.room.clip

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_no_sound
import app.fresence.uikit.Symbol
import app.fresence.uikit.time.clock
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val ClipWarnAt = 50.seconds
internal val ClipSilence = 2.seconds
private const val MIN_AMPLITUDE = 1e-4f
private const val DOT_DIM_ALPHA = 0.25f
private const val DOT_PULSE_MS = 600
private val ClipDotSize = 10.dp
private val ClipMicSize = 20.dp
private val ClipRowGap = 12.dp

internal const val PULSING_DOT = "recording-dot-pulse"
internal const val CLIP_TIMER_TAG = "clip-timer"

@Stable
class ClipLevels {
    var micDead by mutableStateOf(false)
        private set
    var peak by mutableFloatStateOf(0f)
        private set
    private var zeroFrom: Duration? = null

    fun sample(elapsed: Duration, level: Float?, blocked: Boolean = false) {
        peak = level ?: 0f
        val zero = level != null && level < MIN_AMPLITUDE
        if (!zero || zeroFrom?.let { elapsed < it } == true) zeroFrom = null
        if (zero && zeroFrom == null) zeroFrom = elapsed
        micDead = blocked || zeroFrom?.let { elapsed - it >= ClipSilence } == true
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ClipTopRow(recording: Boolean, elapsed: () -> Duration, levels: ClipLevels, modifier: Modifier, end: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val shown by remember(elapsed) { derivedStateOf { elapsed().inWholeSeconds.seconds } }
    val warn by remember(elapsed) { derivedStateOf { elapsed() >= ClipWarnAt } }
    val timerColor by animateColorAsState(if (warn) colors.error else colors.onSurface, MaterialTheme.motionScheme.defaultEffectsSpec())
    val figures = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val dot by animateFloatAsState(if (recording) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
            val dotShown by remember { derivedStateOf { dot > 0f } }
            Box(Modifier.size(ClipDotSize).graphicsLayer { alpha = dot }) { if (dotShown) PulsingDot() }
            Row(Modifier.testTag(CLIP_TIMER_TAG)) {
                Text(clock(shown).text(), style = figures, color = timerColor)
                Text(" / ${clock(ClipMaxLength).text()}", style = figures, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.weight(1f))
        val micOff = animateFloatAsState(if (levels.micDead) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
        val micOffShown by remember { derivedStateOf { micOff.value > 0f } }
        Box(Modifier.padding(start = ClipRowGap).size(ClipMicSize).graphicsLayer { alpha = micOff.value }) {
            if (micOffShown) Symbol("mic_off", size = ClipMicSize, tint = colors.error, contentDescription = stringResource(Res.string.clip_no_sound))
        }
        end()
    }
}

@Composable
private fun PulsingDot() {
    val pulse by rememberInfiniteTransition().animateFloat(
        initialValue = 1f,
        targetValue = DOT_DIM_ALPHA,
        animationSpec = infiniteRepeatable(tween(DOT_PULSE_MS), RepeatMode.Reverse),
    )
    Box(Modifier.fillMaxSize().testTag(PULSING_DOT).graphicsLayer { alpha = pulse }.background(MaterialTheme.colorScheme.error, CircleShape))
}
