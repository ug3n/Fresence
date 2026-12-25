package app.fresence.uikit.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

@Stable
class Stagger(private val startMs: Long, private val stepMs: Long) {
    var moving by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set
    private val alphas = mutableMapOf<Int, Animatable<Float, AnimationVector1D>>()
    private val rises = mutableMapOf<Int, Animatable<Float, AnimationVector1D>>()

    fun alpha(part: Int): Float = if (done) 1f else alphas.getOrPut(part) { Animatable(0f) }.value

    fun rise(part: Int): Float = if (done) 1f else rises.getOrPut(part) { Animatable(0f) }.value

    suspend fun play(parts: Int, began: Long, effects: FiniteAnimationSpec<Float>, rise: FiniteAnimationSpec<Float> = Motion.settle) {
        val scale = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f).toDouble()
        moving = true
        coroutineScope {
            repeat(parts) { part ->
                val alpha = alphas.getOrPut(part) { Animatable(0f) }
                val lift = rises.getOrPut(part) { Animatable(0f) }
                launch {
                    awaitFrame(began + ((startMs + part * stepMs) * scale).toLong())
                    launch { alpha.animateTo(1f, effects) }
                    lift.animateTo(1f, rise)
                }
            }
        }
        moving = false
        done = true
    }

    private suspend fun awaitFrame(at: Long) {
        do {
            val frame = withFrameMillis { it }
        } while (frame < at)
    }
}
