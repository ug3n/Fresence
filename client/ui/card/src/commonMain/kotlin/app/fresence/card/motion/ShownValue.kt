package app.fresence.card.motion

import androidx.compose.animation.VectorConverter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

private class ShownValue<T, V : AnimationVector>(private val value: Animatable<T, V>, private var spec: AnimationSpec<T>) {
    private val time = ShownTimeKeeper()
    private val targets = Channel<T>(Channel.CONFLATED)
    val state = value.asState()

    fun aim(target: T, by: AnimationSpec<T>) {
        spec = by
        targets.trySend(target)
    }

    suspend fun follow() = time.run {
        for (next in targets) launch { if (next != value.targetValue) value.animateTo(next, spec) }
    }
}

@Composable
internal fun shownFloat(target: Float, spec: AnimationSpec<Float>): State<Float> = remember { ShownValue(Animatable(target), spec) }.towards(target, spec)

@Composable
internal fun shownColor(target: Color, spec: AnimationSpec<Color>): State<Color> =
    remember(target.colorSpace) { ShownValue(Animatable(target, Color.VectorConverter(target.colorSpace)), spec) }.towards(target, spec)

@Composable
private fun <T, V : AnimationVector> ShownValue<T, V>.towards(target: T, spec: AnimationSpec<T>): State<T> {
    SideEffect { aim(target, spec) }
    LaunchedEffect(this) { follow() }
    return state
}
