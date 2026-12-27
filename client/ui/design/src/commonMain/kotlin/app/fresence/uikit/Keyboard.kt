package app.fresence.uikit

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * [now] is the height the system reports in this frame, [rest] the one the keyboard stands at when its slide ends.
 * [comesOnFocus]: a field that takes focus brings the keyboard up, and these insets report it.
 */
data class KeyboardInsets(val now: WindowInsets, val rest: WindowInsets, val stood: StoodHeight, val comesOnFocus: Boolean)

/** The height the keyboard had when it last started to close, shared by every window that follows it. */
class StoodHeight {
    internal var height = Int.MAX_VALUE
}

// Null outside tests: a desktop test window has no keyboard of its own to slide.
val LocalKeyboardInsets = compositionLocalOf<KeyboardInsets?> { null }

@Composable
internal expect fun systemKeyboardInsets(): KeyboardInsets

@Composable
fun keyboardInsets(): KeyboardInsets = LocalKeyboardInsets.current ?: systemKeyboardInsets()

// WindowInsets.ime reaches 0 only when the keyboard is fully hidden, the resting height flips as the slide starts,
// so the form changes together with the keyboard both ways.
@Composable
fun keyboardIsOpen(): Boolean = keyboardInsets().rest.getBottom(LocalDensity.current) > 0

private const val KEYBOARD_ARRIVAL_MS = 1_000L

/**
 * For a form whose field takes focus as it shows: true from the first frame, so it is not laid out twice while the keyboard rises.
 * A keyboard not reported within [KEYBOARD_ARRIVAL_MS] is no longer awaited: it floats, misses this window or stays hidden.
 */
@Composable
fun keyboardIsOpenOrComing(): Boolean {
    val open = keyboardIsOpen()
    val comesOnFocus = keyboardInsets().comesOnFocus
    var coming by remember { mutableStateOf(comesOnFocus) }
    if (open) coming = false
    if (coming) {
        LaunchedEffect(Unit) {
            delay(KEYBOARD_ARRIVAL_MS)
            coming = false
        }
    }
    return open || coming
}

/** The keyboard height a layout stands on: follows the slide frame by frame and never jumps. */
@Composable
fun steadyKeyboard(): WindowInsets {
    val keyboard = keyboardInsets()
    val steady = remember(keyboard) { SteadyKeyboard(keyboard) }
    LaunchedEffect(steady) { steady.closeGaps() }
    return steady
}

private const val ROUNDING_PX = 1

// Android may hand a window the keyboard at its resting height a frame or two before the slide starts from 0, and may end
// a slide at another height than it slid to. A slide only lands on the resting height, with a step no longer than its last
// one; a spring takes over the rest of such a step and every step away from the resting height. The slide itself goes no
// higher than the keyboard last stood: a keyboard that is really taller than that is caught up with at the end.
private class SteadyKeyboard(private val keyboard: KeyboardInsets) : WindowInsets {
    private var seen: Int? = null
    private var aim = 0
    private var stride = 0
    private var gap by mutableFloatStateOf(0f)
    private var speed = 0f
    private val absorbed = Channel<Unit>(Channel.CONFLATED)

    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0

    override fun getTop(density: Density) = 0

    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0

    override fun getBottom(density: Density): Int {
        val rest = keyboard.rest.getBottom(density)
        if (rest == 0 && aim > 0 && seen == aim) keyboard.stood.height = aim
        aim = rest
        val reported = keyboard.now.getBottom(density)
        val now = if (reported == rest) reported else min(reported, keyboard.stood.height)
        val before = seen ?: now
        val step = now - before
        val landing = if (before == rest) 0 else step.coerceIn(-stride - ROUNDING_PX, stride + ROUNDING_PX)
        seen = now
        if (step != 0) {
            if (now == rest || before == rest) absorb(landing - step)
            stride = if (now == rest || now < reported) 0 else abs(step)
        }
        return (now + gap).roundToInt().coerceAtLeast(0)
    }

    private fun absorb(step: Int) {
        if (step == 0) return
        gap += step
        absorbed.trySend(Unit)
    }

    suspend fun closeGaps() = absorbed.receiveAsFlow().collectLatest {
        animate(gap, 0f, speed, Motion.page(visibilityThreshold = 0.5f)) { value, velocity ->
            gap = value
            speed = velocity
        }
    }
}

// WindowInsets.safeDrawing minus the keyboard. Excluding the keyboard from safeDrawing instead would drop the navigation bar too while it is open.
val WindowInsets.Companion.safeDrawingWithoutKeyboard: WindowInsets
    @Composable get() = systemBars.union(displayCutout)

val WindowInsets.Companion.safeDrawingAboveKeyboard: WindowInsets
    @Composable get() = safeDrawingWithoutKeyboard.union(steadyKeyboard())

fun KeyEvent.isSendKey(): Boolean = (key == Key.Enter || key == Key.NumPadEnter) && !isShiftPressed

/** Enter sends and Shift+Enter breaks the line; a multi-line field breaks it on both by itself. */
fun Modifier.sendOnEnter(onSend: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.isSendKey() && event.type == KeyEventType.KeyDown) onSend()
    event.isSendKey()
}

// The keyboard never changes the height a bottom sheet reports: AnchoredDraggable restarts its running animation on every anchor change,
// so a sheet still opening would stay where it is until the keyboard stops. It moves up into the room above it and shrinks only the rest.
internal class SheetKeyboard {
    var lift by mutableIntStateOf(0)
        private set
    private var natural = 0

    fun fit(keyboard: WindowInsets, alreadyPadded: WindowInsets): Modifier = Modifier.consumeWindowInsets(keyboard).layout { measurable, constraints ->
        val overlap = (keyboard.getBottom(this) - alreadyPadded.getBottom(this)).coerceAtLeast(0)
        val space = (constraints.maxHeight - overlap).coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minHeight = constraints.minHeight.coerceAtMost(space), maxHeight = space))
        val squeezed = overlap > 0 && placeable.height == space
        natural = if (squeezed) max(natural, placeable.height).coerceAtMost(constraints.maxHeight) else placeable.height
        lift = overlap.coerceAtMost(constraints.maxHeight - natural)
        layout(placeable.width, natural) { placeable.place(0, 0) }
    }
}
