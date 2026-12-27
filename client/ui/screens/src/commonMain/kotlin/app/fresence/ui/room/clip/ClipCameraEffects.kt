package app.fresence.ui.room.clip

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.ClipSession
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

private val ClipZoomDoubling = 64.dp
private const val ZOOM_STEP_MS = 250

internal class ClipZoomState(private val scope: CoroutineScope) {
    var target by mutableStateOf<Float?>(null)
        private set
    private var ramp: Job? = null

    fun stepTo(step: Float, session: ClipSession, haptics: Haptics) {
        val previous = ramp
        target = step
        haptics.play(Haptic.ZOOM_STEP)
        ramp = scope.launch {
            previous?.cancelAndJoin()
            animate(ln(session.zoomRatio), ln(step), animationSpec = tween(ZOOM_STEP_MS)) { logRatio, _ -> session.zoomTo(exp(logRatio)) }
            target = null
        }
    }
}

@Composable
internal fun zoomDoublingPx(): Float = with(LocalDensity.current) { ClipZoomDoubling.toPx() }

internal fun ClipSession.dragZoom(factor: Float, panY: Float, doubling: Float) = zoom(factor * 2f.pow(-panY / doubling))

@Composable
internal fun ClipCameraEffects(session: ClipSession, control: ClipControl, zoom: ClipZoomState, haptics: Haptics, wantsCamera: Boolean, capturing: Boolean) {
    LaunchedEffect(session, wantsCamera) { if (wantsCamera) control.takeFlow.shoot(session) }
    val zoomDoubling = zoomDoublingPx()
    val threshold = with(LocalDensity.current) { ClipSwipeThreshold.toPx() }
    LaunchedEffect(session, control) {
        snapshotFlow { control.gesture.zoomPull }
            .distinctUntilChanged()
            .collect { pull -> if (control.gesture.stage == ClipStage.HOLDING) session.zoomTo(2f.pow(pull * threshold / zoomDoubling)) }
    }
    LaunchedEffect(session, haptics) {
        snapshotFlow { session.zoomRatio.toInt() }
            .distinctUntilChanged()
            .drop(1)
            .collect { if (zoom.target == null) haptics.play(Haptic.ZOOM_STEP) }
    }
    LaunchedEffect(control, session, capturing) {
        if (capturing) control.capture(session)
    }
}
