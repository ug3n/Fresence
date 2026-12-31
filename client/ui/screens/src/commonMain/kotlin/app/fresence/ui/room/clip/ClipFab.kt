package app.fresence.ui.room.clip

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_fab_hold
import app.fresence.ui.resources.media_add
import app.fresence.ui.room.CameraGlyph
import app.fresence.ui.room.FabGlyph
import app.fresence.ui.room.FabUpload
import app.fresence.ui.room.LocalRoomSwipe
import app.fresence.uikit.Button
import app.fresence.uikit.inset
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val ClipCatchReach = 24.dp
private val RECORD_DISC_SCALE = ClipRecordSize / ClipFabSize
private val RECORD_GLYPH_SCALE = ClipRecordGlyph / ClipFabGlyph

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ClipFab(recorder: ClipRecorder, control: ClipControl, menuOpen: Boolean, onTap: () -> Unit, upload: FabUpload = FabUpload()) {
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { ClipSwipeThreshold.toPx() }
    val catchReach = with(LocalDensity.current) { ClipCatchReach.toPx() }
    val latestMenuOpen by rememberUpdatedState(menuOpen)
    val latestOnTap by rememberUpdatedState(onTap)
    val description = stringResource(Res.string.media_add)
    val covered by remember(control) { derivedStateOf { control.gesture.live && control.gesture.revealed } }
    val coverAlpha by animateFloatAsState(if (covered) 0f else 1f, MaterialTheme.motionScheme.fastEffectsSpec())
    val hinted = control.hints.tried == 0 && !menuOpen && !upload.sending
    control.answer.Expires()
    val answer = control.answer.value
    val lastAnswer = key(control) { lastWhile(answer, answer != null) }
    val labeled = hinted || answer != null
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(answer?.fill(colors) ?: colors.primaryContainer, MaterialTheme.motionScheme.fastEffectsSpec())
    val ink by animateColorAsState(answer?.ink(colors) ?: colors.onPrimaryContainer, MaterialTheme.motionScheme.fastEffectsSpec())
    LocalRoomSwipe.current?.let { swipe -> SideEffect { swipe.fabLabeled = hinted } }
    LaunchedEffect(recorder, control.camera) { recorder.camera = control.camera }
    LaunchedEffect(control, threshold, catchReach) {
        snapshotFlow { control.gesture.takeIf { it.stage == ClipStage.HOLDING }?.let { Offset(it.knobX, it.knobY) * threshold } ?: Offset.Zero }
            .collectLatest { target ->
                // A finger moves every frame, and every restarted animateTo spends its first frame at the start value, so a spring never leaves it
                if (target == Offset.Zero) {
                    control.pull.animateTo(target, Motion.page(Offset.VisibilityThreshold))
                } else {
                    val jump = target - control.pull.value
                    if (jump.getDistance() > catchReach) {
                        control.lag.snapTo(control.lag.value - jump)
                        scope.launch { control.lag.animateTo(Offset.Zero, Motion.page(Offset.VisibilityThreshold)) }
                    }
                    control.pull.snapTo(target)
                }
            }
    }
    LaunchedEffect(recorder, control) {
        val sync = ClipHintsSync(control.hints)
        snapshotFlow { control.hints to recorder.hints }.collect { (inControl, inRecorder) ->
            val winner = sync.resolve(inControl, inRecorder)
            if (inControl != winner) control.hints = winner
            if (inRecorder != winner) recorder.hints = winner
        }
    }
    Surface(
        shape = CircleShape,
        color = fill,
        contentColor = ink,
        modifier = Modifier
            .touchOutset()
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .pointerInput(recorder, control, threshold) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (latestMenuOpen) {
                        if (waitForUpOrCancellation() != null) latestOnTap()
                        return@awaitEachGesture
                    }
                    if (!recorder.permitted) {
                        when (withTimeoutOrNull(ClipStartDelay.inWholeMilliseconds) { waitForUpOrCancellation() != null }) {
                            true -> latestOnTap()
                            false -> {}
                            null -> scope.askClipPermissions(recorder, control)
                        }
                        return@awaitEachGesture
                    }
                    control.press()
                    followHold(control, down, threshold)
                    if (control.gesture.stage == ClipStage.TAPPED) latestOnTap()
                }
            }
            .padding(ClipFabTouchPad)
            .onGloballyPositioned { control.fab = it }
            .heightIn(min = ClipFabSize)
            .widthIn(min = ClipFabSize)
            .graphicsLayer {
                translationX = control.knob.x
                translationY = control.knob.y
                alpha = coverAlpha
                scaleX = if (labeled) 1f else lerp(1f, RECORD_DISC_SCALE, control.grown)
                scaleY = scaleX
            },
    ) {
        val motion = MaterialTheme.motionScheme
        val start by animateDpAsState(if (labeled) 16.dp else 0.dp, Motion.drawer)
        val end by animateDpAsState(if (labeled) 20.dp else 0.dp, Motion.drawer)
        Row(
            Modifier
                .graphicsLayer {
                    scaleX = if (labeled) 1f else lerp(1f, RECORD_GLYPH_SCALE, control.grown) / lerp(1f, RECORD_DISC_SCALE, control.grown)
                    scaleY = scaleX
                }
                .inset(start = { start }, end = { end }),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FabGlyph(upload.checked, { ink }) { CameraGlyph(control.camera, { ink }, size = ClipFabGlyph, cross = menuOpen) }
            AnimatedVisibility(
                labeled,
                enter = expandHorizontally(Motion.panel()) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkHorizontally(Motion.panel()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                val said = answer ?: lastAnswer.takeIf { !hinted }
                if (said == null) {
                    ClipFabLabel()
                } else {
                    ClipFabAnswer(said)
                }
            }
        }
    }
}

internal fun ClipAnswer.fill(scheme: ColorScheme) = if (locked) scheme.inverseSurface else scheme.errorContainer

internal fun ClipAnswer.ink(scheme: ColorScheme) = if (locked) scheme.inverseOnSurface else scheme.onErrorContainer

@Composable
internal fun ClipFabAnswer(answer: ClipAnswer) {
    val text = stringResource(answer.text)
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge, maxLines = 2)
    }
}

@Composable
internal fun ClipFabLabel() =
    Text(stringResource(Res.string.clip_fab_hold), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)

internal suspend fun AwaitPointerEventScope.followHold(control: ClipControl, down: PointerInputChange, threshold: Float) {
    var lifted = false
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                lifted = !change.isConsumed
                break
            }
            change.consume()
            val offset = change.position - down.position
            control.drag(offset.x, offset.y, threshold)
        }
    } finally {
        if (lifted) control.release() else control.interrupt()
    }
}

internal val ClipFabTouchPad = (ClipFabTouch - ClipFabSize) / 2

internal fun Modifier.touchOutset(): Modifier = layout { measurable, constraints ->
    val pad = ClipFabTouchPad.roundToPx()
    val placeable = measurable.measure(constraints.offset(2 * pad, 2 * pad))
    layout(placeable.width - 2 * pad, placeable.height - 2 * pad) { placeable.place(-pad, -pad) }
}

internal val FabDipGap = 4.dp
private const val DIP_THRESHOLD = 0.5f

class FabDip internal constructor(private val scope: CoroutineScope) {
    var value by mutableFloatStateOf(0f)
        private set
    internal var homeTop by mutableFloatStateOf(Float.NaN)
    internal var room = 0f
    private var owner: Any? = null
    private var edge = 0f
    private var lifting: Job? = null

    internal val shown: Boolean get() = homeTop.isFinite()

    internal fun follow(px: Float, by: Any, edge: Float) {
        lifting?.cancel()
        owner = by
        this.edge = edge
        value = px.coerceIn(0f, room)
    }

    internal fun track(by: Any, bottom: Float) {
        if (owner != by) return
        val need = bottom + edge - homeTop
        if (need > value + 1f) lift() else follow(need, by, edge)
    }

    internal fun release(by: Any) {
        if (owner == by) lift()
    }

    internal fun lift() {
        owner = null
        if (value == 0f) return
        lifting?.cancel()
        lifting = scope.launch { animate(value, 0f, animationSpec = Motion.panel(DIP_THRESHOLD)) { now, _ -> value = now } }
    }
}

internal fun CoroutineScope.askClipPermissions(recorder: ClipRecorder, control: ClipControl) = launch {
    if (!recorder.requestPermissions()) control.answer.show(recorder.refusal ?: ClipAnswer.DENIED)
}
