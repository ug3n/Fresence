@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Tiles of a section that is closing: a clip keeps its video until the section is gone instead of dropping it when the
// clip crosses its on-screen share, since taking a TextureView off the window costs the move a frame.
val LocalTilesClosing = compositionLocalOf<() -> Boolean> { { false } }

val LocalRoomStill = staticCompositionLocalOf<RoomStillness?> { null }

private val RoomPausedAfter = 1.seconds
private val RoomStillAfter = 3.seconds
private val RoomAttendedFor = 1.minutes

private enum class Quiet { AWAY, IN_USE, PAUSED, STILL, LEFT_ALONE }

@Stable
class RoomStillness {
    private var touches by mutableIntStateOf(0)

    private var quiet by mutableStateOf(Quiet.AWAY)

    val still: Boolean get() = quiet == Quiet.STILL || quiet == Quiet.LEFT_ALONE

    val calm: Boolean get() = (quiet == Quiet.PAUSED || quiet == Quiet.STILL) && !pressed

    val attended: Boolean get() = quiet != Quiet.AWAY && quiet != Quiet.LEFT_ALONE

    private var pressed by mutableStateOf(false)

    var presses by mutableIntStateOf(0)
        private set

    var pressedAt by mutableStateOf(Offset.Zero)
        private set

    private var place: LayoutCoordinates? = null

    val watcher: Modifier = Modifier.onPreviewKeyEvent {
        touches++
        false
    }.onPlaced { place = it }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                touches++
                pressed = changes.any { it.pressed }
                changes.firstOrNull { it.changedToDownIgnoreConsumed() }?.let { down ->
                    place?.takeIf { it.isAttached }?.let { pressedAt = it.localToRoot(down.position) }
                    presses++
                }
            }
        }
    }

    suspend fun watch(moving: () -> Boolean, shown: () -> Boolean) {
        snapshotFlow { Triple(touches, moving(), shown()) }.collectLatest { (_, moving, shown) ->
            quiet = if (shown) Quiet.IN_USE else Quiet.AWAY
            if (moving || !shown) return@collectLatest
            var since = Duration.ZERO
            for ((after, next) in listOf(RoomPausedAfter to Quiet.PAUSED, RoomStillAfter to Quiet.STILL, RoomAttendedFor to Quiet.LEFT_ALONE)) {
                delay(after - since)
                since = after
                quiet = next
            }
        }
    }
}

private const val REVEAL_MS = 900
private const val REVEAL_RING_ALPHA = 0.6f
private const val REVEAL_FADE_IN_SHARE = 0.12f
private const val REVEAL_HOLD_SHARE = 0.3f
private val RevealDrift = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val RevealFadeOut = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val RevealRingGap = 2.dp
private val RevealRingTravel = 5.dp
private val RevealRingWidth = 1.5.dp

class Revealing(val type: WidgetKind, val opens: Boolean = false, val onDone: () -> Unit = {}, val serial: Int = 0, val item: String? = null)

@Composable
fun Modifier.revealPulse(pulse: Revealing, shape: Shape): Modifier {
    val progress = remember { Animatable(0f) }
    val bringIntoView = remember { BringIntoViewRequester() }
    val ring = MaterialTheme.colorScheme.primary
    LaunchedEffect(pulse.serial) {
        bringIntoView.bringIntoView()
        progress.snapTo(0f)
        progress.animateTo(1f, tween(REVEAL_MS, easing = LinearEasing))
        progress.snapTo(0f)
        pulse.onDone()
    }
    return bringIntoViewRequester(bringIntoView)
        .drawWithContent {
            drawContent()
            val t = progress.value
            val alpha = REVEAL_RING_ALPHA * when {
                t < REVEAL_FADE_IN_SHARE -> t / REVEAL_FADE_IN_SHARE
                else -> 1f - RevealFadeOut.transform(((t - REVEAL_HOLD_SHARE) / (1f - REVEAL_HOLD_SHARE)).coerceIn(0f, 1f))
            }
            if (t == 0f || alpha <= 0f) return@drawWithContent
            val gap = RevealRingGap.toPx() + RevealRingTravel.toPx() * RevealDrift.transform(t) + RevealRingWidth.toPx() / 2
            val outline = shape.createOutline(Size(size.width + gap * 2, size.height + gap * 2), layoutDirection, this)
            translate(-gap, -gap) { drawOutline(outline, ring.copy(alpha = alpha), style = Stroke(RevealRingWidth.toPx())) }
        }
}

@Stable
class TileArrival(val alpha: (Int) -> Float, val scale: (Int) -> Float, val value: (Int) -> Float)

fun Modifier.sweptIn(progress: () -> Float): Modifier = drawWithContent {
    val shown = progress()
    if (shown >= 1f) return@drawWithContent drawContent()
    clipRect(right = size.width * shown) { this@drawWithContent.drawContent() }
}
