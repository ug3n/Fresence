package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

internal const val LAND_LIFT = 1.06f
private const val LAND_DAMPING = 0.38f
private const val LAND_REST = 0.002f
private val ContactDrift = 0.5.dp
internal val LandPress = Motion.pendulum(LAND_DAMPING, LAND_REST)
private val FlightSpring = Motion.panel(Motion.RestFraction)

@Stable
internal class Flight(private val scope: CoroutineScope, private val density: Density, private val effects: FiniteAnimationSpec<Float>) {
    var lifted by mutableStateOf(false)
    var slot = Rect.Zero
    var card: () -> Rect? = { null }
    val bounds = Animatable(Rect.Zero, Rect.VectorConverter)
    val travel = Animatable(0f)
    val tilt = Animatable(0f)
    val lift = Animatable(1f)
    val chrome = Animatable(1f)

    var fading by mutableStateOf(false)
        private set
    var stack = 0
    val landing: Rect? get() = card()?.let { stickerSlot(it, density, stack + 1) }

    val rect: Rect get() = landing?.let { lerp(bounds.value, it, travel.value) } ?: bounds.value

    fun release(landedTilt: Float, onContact: () -> Unit, onLanded: suspend () -> Boolean) {
        val target = landing
        lifted = true
        fading = target == null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bounds.snapTo(slot)
            travel.snapTo(0f)
            val landed = if (target == null) {
                chrome.animateTo(0f, effects)
                onLanded()
            } else {
                launch { chrome.animateTo(0f, effects) }
                launch { tilt.animateTo(landedTilt, Motion.panel()) }
                launch { lift.animateTo(LAND_LIFT, Motion.page(LAND_REST)) }
                val distance = maxOf((target.center - bounds.value.center).getDistance(), abs(target.width - bounds.value.width))
                val flown = launch { travel.animateTo(1f, FlightSpring) }
                snapshotFlow { (1f - travel.value) * distance }.first { it <= with(density) { ContactDrift.toPx() } }
                onContact()
                lift.stop()
                lift.animateTo(1f, LandPress)
                flown.join()
                onLanded()
            }
            if (!landed) {
                launch { tilt.animateTo(0f) }
                launch { chrome.animateTo(1f, effects) }
                bounds.snapTo(rect)
                travel.snapTo(0f)
                bounds.animateTo(slot, Motion.panel())
                lifted = false
            }
        }
    }
}
