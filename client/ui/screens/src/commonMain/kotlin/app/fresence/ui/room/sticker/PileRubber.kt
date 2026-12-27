package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

private const val STRETCH = 0.62f
private const val STRETCH_FROM_DP = 200f
private const val STRETCH_SPAN_DP = 230f
private const val SHIVER_DP = 2.4f
private const val HALF_TURN = 180f

@Stable
internal class NoteRubber {
    private var pull by mutableStateOf(Offset.Zero)
    private val taut = Animatable(0f)
    private val shiver = Animatable(0f)
    private var shaking: Job? = null

    fun follow(to: Offset) {
        pull = to
    }

    fun tighten(scope: CoroutineScope) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { taut.animateTo(1f, Motion.rubberTaut) }
        shaking?.cancel()
        shaking = scope.launch(start = CoroutineStart.UNDISPATCHED) { shiver.animateTo(1f, Motion.rubberShiver) }
    }

    fun slacken(scope: CoroutineScope) {
        shaking?.cancel()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { shiver.snapTo(0f) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { taut.animateTo(0f, Motion.rubberBack) }
    }

    fun flattened(peel: Offset): Offset = peel * (1f - taut.value.coerceIn(0f, 1f))

    private fun strain(density: Float) = tanh((pull.getDistance() / density - STRETCH_FROM_DP).coerceAtLeast(0f) / STRETCH_SPAN_DP) * taut.value

    val stretched: Modifier = Modifier.drawWithContent {
        val strain = strain(density)
        if (strain == 0f) return@drawWithContent drawContent()
        val long = 1f + STRETCH * strain
        val along = pull / pull.getDistance()
        val shake = Offset(-along.y, along.x) * (SHIVER_DP * density * strain * strain * sin(2f * PI.toFloat() * shiver.value))
        val farSideStays = along * (size.width / 2f * (long - 1f))
        val degrees = atan2(along.y, along.x) * HALF_TURN / PI.toFloat()
        withTransform({
            translate(farSideStays.x + shake.x, farSideStays.y + shake.y)
            rotate(degrees)
            scale(long, 1f / sqrt(long))
            rotate(-degrees)
        }) { this@drawWithContent.drawContent() }
    }
}
