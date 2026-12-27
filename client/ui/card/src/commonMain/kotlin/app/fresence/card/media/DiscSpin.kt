package app.fresence.card.media

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.eachSlowFrame
import app.fresence.uikit.theme.Motion
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.DurationUnit

internal const val SPIN_TURN_MS = 12_000
private const val MS_PER_S = 1000f
internal const val DISC_DEGREES_PER_S = 360f * MS_PER_S / SPIN_TURN_MS

@Stable
internal class DiscSpin {
    var angle by mutableFloatStateOf(0f)
        private set
    private var speed = 0f

    suspend fun play() {
        glide(DISC_DEGREES_PER_S, Motion.DiscRampMs, Motion.discSpinUp)
        speed = DISC_DEGREES_PER_S
        var last: Long? = null
        eachSlowFrame { nanos ->
            val passed = (nanos - (last ?: nanos)).nanoseconds
            angle += speed * passed.toDouble(DurationUnit.SECONDS).toFloat()
            last = nanos
        }
    }

    suspend fun coast() {
        if (speed > 0f) glide(speed, Motion.DiscCoastMs, Motion.discSpinDown)
        speed = 0f
    }

    private suspend fun glide(fastest: Float, ms: Int, spec: FiniteAnimationSpec<Float>) {
        animate(angle, angle + fastest * ms / MS_PER_S / 2, animationSpec = spec) { value, velocity ->
            angle = value
            speed = velocity
        }
    }
}
