package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.fresence.uikit.LayerBack
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Stable
internal class SheetCarry(val scope: CoroutineScope) {
    private val reveal = Animatable(0f)
    var travel = 1f
    val back = LayerBack.carry(
        value = { (1f - reveal.value) * travel },
        velocity = { -reveal.velocity * travel },
        take = { scope.launch(start = CoroutineStart.UNDISPATCHED) { reveal.snapTo(1f) } },
    )
    private val carried: Boolean get() = back.active || back.moving || back.closing

    val shown: Float get() = if (carried) 1f - back.value / travel.coerceAtLeast(1f) else reveal.value
    val below: Float get() = (1f - shown) * travel

    val moving: Boolean get() = reveal.isRunning || back.moving

    fun keep() {
        if (!back.closing) return
        val from = shown
        scope.launch(start = CoroutineStart.UNDISPATCHED) { reveal.snapTo(from) }
    }

    suspend fun reveal(goal: Float) {
        if (back.closing) reveal.snapTo(goal) else reveal.animateTo(goal, Motion.panel(Motion.RestFraction))
    }
}

@Composable
internal fun rememberSheetCarry(): SheetCarry {
    val scope = rememberCoroutineScope()
    return remember { SheetCarry(scope) }
}
