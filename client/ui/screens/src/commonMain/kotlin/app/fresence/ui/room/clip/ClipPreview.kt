package app.fresence.ui.room.clip

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_delete
import app.fresence.uikit.IconButton
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.clearOf
import app.fresence.uikit.rememberNoticeSlot
import app.fresence.uikit.theme.Motion
import fresence.local.v1.ViewfinderShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.seconds

private val ClipGestureHeadroom = ClipHintReach + 52.dp

private val ClipShortColumn = 300.dp

// Must clear the trim panel, which hangs under Edit, above Send.
private val ClipShortHeadroom = ClipHintReach + 26.dp
private val ClipTopRowFloor = 200.dp
private val ClipFrameMaxSize = 420.dp
private val ClipCornerTop = 4.dp
private val ClipCornerSize = 48.dp
private val ClipDeleteSlot = 24.dp
private val ClipDeleteTouch = 48.dp
private val ClipDeleteGap = 12.dp
private val ClipFlashSize = 44.dp
private val ClipFlashInset = 12.dp
val ClipFocusRadius = 32.dp
private val ClipFocusStroke = 1.5.dp
const val FOCUS_RING_GROWTH = 1.4f
private val FocusRingHold = 1.seconds
const val CLIP_FOCUS_TAG = "clip-focus"
private const val CANCEL_SCALE = 0.6f
private const val LANDING_ARC = 0.12f

internal class ClipPreviewState {
    var width by mutableIntStateOf(0)
    var focusTap by mutableStateOf<FocusTap?>(null)
}

@Composable
internal fun BoxScope.ClipPreviewColumn(
    session: ClipSession,
    control: ClipControl,
    screen: ClipOverlayScreen,
    zoom: ClipZoomState,
    view: ClipPreviewState,
    motion: ClipOverlayMotion,
    levels: ClipLevels,
    anchor: Offset?,
    shown: ClipStage,
    previewWidth: Int,
    onPlaceEdit: (LayoutCoordinates) -> Unit,
) {
    val reach = anchor?.let { with(LocalDensity.current) { it.y.toDp() } }
    val short = reach != null && reach - ClipGestureHeadroom < ClipShortColumn
    val previewArea = if (reach == null) {
        Modifier.fillMaxSize()
    } else {
        val open = (reach - if (short) ClipShortHeadroom else ClipGestureHeadroom).coerceAtLeast(0.dp)
        Modifier.fillMaxWidth().clearOfRooms(open, reach, { screen.roomsHeight }, { motion.reviewGrowth.value })
    }
    val notice = rememberNoticeSlot()
    NoticeSlot(Modifier.align(Alignment.TopCenter).zIndex(if (short) 1f else 0f).statusBarsPadding(), notice, top = ClipCornerTop)
    Column(
        previewArea.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
            .then(if (short) Modifier else Modifier.clearOf(notice, ClipCornerTop + ClipCornerSize)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        ClipPreviewTop(control, screen, levels, previewWidth, short)
        val steps = zoomSteps(session.minZoom, session.maxZoom)
        val stepsShown = (shown == ClipStage.LOCKED || shown == ClipStage.HOLDING) && steps.isNotEmpty()
        ClipPreviewFrame(session, control, screen, view, shown, stepsShown)
        ClipPreviewActions(session, control, screen, zoom, motion, steps, stepsShown, motion.morphing(shown), onPlaceEdit)
    }
}

@Composable
private fun ClipPreviewTop(control: ClipControl, screen: ClipOverlayScreen, levels: ClipLevels, previewWidth: Int, short: Boolean) {
    val gesture = control.steady
    val editing = control.takeFlow.phase.overlay.trimming
    val density = LocalDensity.current
    val elapsed = remember(control) { { control.elapsed } }
    val paused = gesture.stage == ClipStage.REVIEWING
    val topAlpha by animateFloatAsState(if (paused && editing) 0f else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    if (short && paused && editing) return
    val deleteShown = gesture.stage == ClipStage.REVIEWING && !editing
    val floor = if (short) ClipTopRowFloor else 0.dp
    ClipTopRow(
        gesture.recording,
        elapsed,
        levels,
        previewWidth.takeIf {
            it > 0
        }?.let { Modifier.width(with(density) { it.toDp() }.coerceAtLeast(floor)) }.orFill().padding(horizontal = ClipFrameInset).graphicsLayer {
            alpha =
                topAlpha * (1f - screen.leaving.value)
        },
    ) {
        ClipDelete(deleteShown, control::cancel)
    }
}

@Composable
private fun ColumnScope.ClipPreviewFrame(
    session: ClipSession,
    control: ClipControl,
    screen: ClipOverlayScreen,
    view: ClipPreviewState,
    shown: ClipStage,
    stepsShown: Boolean,
) {
    val flying = control.takeFlow.phase.send.flying
    val cancelled = control.steady.stage == ClipStage.CANCELLED
    Box(
        Modifier
            .weight(1f, fill = false)
            .widthIn(max = ClipFrameMaxSize)
            .square()
            .onGloballyPositioned { screen.preview = it }
            .onSizeChanged { view.width = it.width }
            .graphicsLayer {
                val t = screen.leaving.value
                val home = rectIn(screen.overlay, screen.preview)
                val fab = rectIn(screen.overlay, control.fab)
                if (flying && home != null && fab != null) {
                    val shrink = landingShrink(t)
                    val path = (fab.center - home.center).getDistance()
                    scaleX = (1f + (ClipLandingPicture.toPx() / (size.width - 2 * ClipFrameInset.toPx()) - 1f) * shrink) * screen.landing.lift.value
                    translationX = (fab.center.x - home.center.x) * t
                    translationY = (fab.center.y - home.center.y) * t - sin(PI.toFloat() * t.coerceIn(0f, 1f)) * LANDING_ARC * path
                } else {
                    scaleX = if (cancelled) 1f + (CANCEL_SCALE - 1f) * t else 1f
                    alpha = 1f - t
                }
                scaleY = scaleX
            },
    ) {
        ClipPreviewLayers(session, control, screen, view, shown, stepsShown)
    }
}

@Composable
private fun BoxScope.ClipPreviewLayers(
    session: ClipSession,
    control: ClipControl,
    screen: ClipOverlayScreen,
    view: ClipPreviewState,
    shown: ClipStage,
    stepsShown: Boolean,
) {
    val gesture = control.steady
    val phase = control.takeFlow.phase
    val flying = phase.send.flying
    val zoomDoubling = zoomDoublingPx()
    val transform: suspend PointerInputScope.() -> Unit = {
        detectTransformGestures { _, pan, zoom, _ -> session.dragZoom(zoom, pan.y, zoomDoubling) }
    }
    val viewfinder = control.viewfinder
    val frame = remember(viewfinder) { ViewfinderFrame(viewfinder) }
    val inner = Modifier.fillMaxSize().padding(ClipFrameInset).graphicsLayer {
        shape = frame.at(if (flying) landingShrink(screen.leaving.value).coerceIn(0f, 1f) else 0f)
        clip = true
        // The shape must cut the finished picture once: a viewfinder's opaque ground shows through an edge cut per draw.
        compositingStrategy = CompositingStrategy.Offscreen
    }
    val reviewed = phase.editor
    val focusing = Modifier.pointerInput(session, control) {
        detectTapGestures { at ->
            if (control.gesture.stage != ClipStage.LOCKED) return@detectTapGestures
            session.focus(Offset(at.x / size.width, at.y / size.height))
            view.focusTap = FocusTap(at, control.gesture.camera)
        }
    }
    session.Viewfinder(inner.pointerInput(session, block = transform).then(focusing))
    FocusRing(view.focusTap, shown == ClipStage.LOCKED && gesture.camera == view.focusTap?.camera, inner)
    session.torch?.let { torch ->
        PreviewFlash(torch, gesture.recording, { session.torch(!torch) }, flashPlace(viewfinder))
    }
    Crossfade(reviewed, inner, MaterialTheme.motionScheme.defaultEffectsSpec<Float>()) { editor ->
        if (editor != null) ClipTrimPlayer(editor, Modifier.fillMaxSize(), enabled = editor === reviewed)
    }
    if (reviewed != null) ClipTrimBadges(reviewed)
    screen.landing.cover?.let { cover ->
        Image(cover, null, inner.graphicsLayer { alpha = screen.landing.coverShown.value }, contentScale = ContentScale.Crop)
    }
    val paused = gesture.stage == ClipStage.REVIEWING
    if (!paused && !stepsShown) ZoomLabel(session.zoomRatio, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
}

@Composable
private fun ClipPreviewActions(
    session: ClipSession,
    control: ClipControl,
    screen: ClipOverlayScreen,
    zoom: ClipZoomState,
    motion: ClipOverlayMotion,
    steps: List<Float>,
    stepsShown: Boolean,
    actionsShown: Boolean,
    onPlaceEdit: (LayoutCoordinates) -> Unit,
) {
    val gesture = control.steady
    val flow = control.takeFlow
    Box(Modifier.height(ClipZoomStepSize).graphicsLayer { alpha = 1f - screen.leaving.value }, contentAlignment = Alignment.Center) {
        if (steps.isNotEmpty()) {
            val stepsAlpha by animateFloatAsState(if (stepsShown) 1f else 0f, if (stepsShown) Motion.swapIn else Motion.swapOut)
            ZoomSteps(steps, session.zoomRatio, zoom.target, Modifier.graphicsLayer { alpha = stepsAlpha }) { target ->
                if (stepsShown) zoom.stepTo(target, session, screen.haptics)
            }
        }
        if (actionsShown) {
            val phase = flow.phase
            val idle = gesture.stage == ClipStage.REVIEWING && phase.send.kept == null
            ReviewActions(
                growth = { motion.reviewGrowth.value },
                resumable = idle && gesture.resumable,
                editable = idle && phase.editor != null,
                editing = phase.overlay.trimming,
                onResume = control::resume,
                onEdit = flow::toggleEdit,
                editModifier = Modifier.onGloballyPositioned(onPlaceEdit),
                modifier = Modifier,
            )
        }
    }
}

private fun BoxScope.flashPlace(shape: ViewfinderShape): Modifier = if (shape == ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED) {
    Modifier.align(Alignment.TopEnd).padding(ClipFrameInset + ClipFlashInset)
} else {
    Modifier.fillMaxSize().layout { measurable, constraints ->
        val button = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val frame = ClipFrameInset.toPx()
        val rim = rimPoint(shape, constraints.maxWidth - 2 * frame)
        layout(constraints.maxWidth, constraints.maxHeight) {
            button.place((frame + rim.x - button.width / 2f).roundToInt(), (frame + rim.y - button.height / 2f).roundToInt())
        }
    }
}

@Composable
private fun PreviewFlash(on: Boolean, shown: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val alpha = animateFloatAsState(if (shown) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val seen by remember { derivedStateOf { alpha.value > 0f } }
    if (seen) FlashButton(on, onClick, modifier.size(ClipFlashSize).graphicsLayer { this.alpha = alpha.value })
}

@Composable
private fun ClipDelete(shown: Boolean, onDelete: () -> Unit) {
    val alpha = animateFloatAsState(if (shown) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    val seen by remember { derivedStateOf { alpha.value > 0f } }
    val delete = stringResource(Res.string.clip_delete)
    Box(Modifier.padding(start = ClipDeleteGap).size(ClipDeleteSlot), contentAlignment = Alignment.Center) {
        if (seen) {
            Tooltip(delete, Modifier.requiredSize(ClipDeleteTouch).graphicsLayer { this.alpha = alpha.value }) {
                IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes()) {
                    Symbol("delete", tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = delete)
                }
            }
        }
    }
}

// aspectRatio sizes by width when no height is left, and the preview then covers the controls.
private fun Modifier.square(): Modifier = layout { measurable, constraints ->
    val side = minOf(constraints.maxWidth, constraints.maxHeight)
    val placeable = measurable.measure(Constraints.fixed(side, side))
    layout(side, side) { placeable.place(0, 0) }
}

private fun Modifier.clearOfRooms(open: Dp, reach: Dp, rooms: () -> Int, review: () -> Float): Modifier = layout { measurable, constraints ->
    val full = open.roundToPx()
    val aboveRooms = (reach - ClipSendLift).roundToPx() - rooms()
    val cleared = aboveRooms.coerceIn(minOf(full, ClipShortColumn.roundToPx()), full)
    val height = constraints.constrainHeight(full - ((full - cleared) * review()).roundToInt())
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.place(0, 0) }
}

private fun Modifier?.orFill(): Modifier = this ?: Modifier.fillMaxWidth().widthIn(max = ClipFrameMaxSize)

internal class FocusTap(val at: Offset, val camera: ClipCamera) {
    var shown = false
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun FocusRing(tap: FocusTap?, live: Boolean, modifier: Modifier) {
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    val appear = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(tap, live) {
        if (tap == null || !live || tap.shown) {
            alpha.animateTo(0f, fade)
            return@LaunchedEffect
        }
        tap.shown = true
        launch {
            scale.snapTo(FOCUS_RING_GROWTH)
            scale.animateTo(1f, Motion.arrive(Motion.RestFraction))
        }
        alpha.animateTo(1f, appear)
        delay(FocusRingHold)
        alpha.animateTo(0f, fade)
    }
    if (tap == null || alpha.value == 0f) return
    Canvas(modifier.testTag(CLIP_FOCUS_TAG)) {
        drawCircle(Color.White, ClipFocusRadius.toPx() * scale.value, tap.at, alpha.value, Stroke(ClipFocusStroke.toPx()))
    }
}
