package app.fresence.ui.media.capture

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import app.fresence.uikit.theme.Motion

private const val FRAME_COMES_AT = 0.1f
private const val FRAME_COMES_OVER = 0.3f

@Stable
internal class CapturePhase(open: State<Float>, list: State<Float>, live: State<Float>, blocked: State<Float>, edit: State<Float>) {
    val open by open
    val edit by edit
    val list by list
    val blocked by blocked
    private val live by live

    val framed get() = ((open - FRAME_COMES_AT) / FRAME_COMES_OVER).coerceIn(0f, 1f)
    val controls get() = coming(open)
    val grid get() = controls * leaving(list) * unedited
    val unedited get() = leaving(edit)
    val editShown get() = controls * coming(edit)
    val editStarted get() = edit > 0f
    val page get() = controls * coming(list)
    val resting get() = leaving(live)
    val recording get() = coming(live)

    fun dimmed(off: Float) = 1f - (1f - DIMMED) * off * leaving(list)
}

internal fun leaving(progress: Float) = (1f - progress * 2f).coerceIn(0f, 1f)

internal fun coming(progress: Float) = (progress * 2f - 1f).coerceIn(0f, 1f)

@Composable
internal fun shownWhen(visible: Boolean): State<Float> = animateFloatAsState(if (visible) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())

@Composable
internal fun movedTo(target: Float, byFinger: Boolean = false): State<Float> =
    animateFloatAsState(target, if (byFinger) snap() else Motion.panel(Motion.RestFraction))

@Composable
internal fun movedTo(target: Offset): State<Offset> = animateOffsetAsState(target, Motion.panel(Offset(Motion.RestFraction, Motion.RestFraction)))

// Starts from closed, so a camera composed already open still grows from the button.
@Composable
internal fun openAmount(shown: MutableTransitionState<Boolean>): State<Float> = rememberTransition(shown, label = "capture")
    .animateFloat(
        transitionSpec = { Motion.route(Motion.RestFraction) },
        label = "open",
    ) { if (it) 1f else 0f }

@Composable
internal fun capturePhase(state: CaptureState, editing: Boolean): CapturePhase {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = state.open
    val open = openAmount(shown)
    val list = movedTo(if (state.stage == CaptureStage.Looking) 1f else 0f)
    val live = shownWhen(state.recording)
    val blocked = shownWhen(state.blocked != null)
    val edit = movedTo(if (editing) 1f else 0f)
    return remember(open, list, live, blocked, edit) { CapturePhase(open, list, live, blocked, edit) }
}
