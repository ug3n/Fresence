package app.fresence.ui.room.clip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.KeepScreenTurn
import app.fresence.ui.room.ScreenBrightness
import app.fresence.uikit.BackHandler
import app.fresence.uikit.blockTouches
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.fallbackColorScheme

val ClipFabSize = 56.dp
internal val FabMargin = 16.dp
internal val PictureInset = 8.dp
internal val ClipFabTouch = 56.dp
internal val ClipFabGlyph = 24.dp
internal val ClipRecordGlyph = 24.dp
internal val ClipSwipeThreshold = 72.dp
internal val ClipHintReach = 120.dp
internal val ClipHintSize = 44.dp
internal val ClipRecordSize = 64.dp
internal val ClipFrameInset = 8.dp
internal val ClipFrameCorner = 28.dp
internal val ClipControlHeight = 56.dp
internal val ClipLockedGap = 32.dp
internal val ClipLockedStep = ClipControlHeight + ClipLockedGap
internal const val OVERLAY_ALPHA = 0.94f

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:parameter-naming", "ktlint:standard:max-line-length")
fun ClipOverlay(recorder: ClipRecorder, control: ClipControl, post: ClipSender) {
    val turn by remember(control) { derivedStateOf { control.steady.turn } }
    KeepScreenTurn(turn)
    val idle by remember(control) { derivedStateOf { control.steady.stage == ClipStage.IDLE } }
    if (idle) return
    val session = recorder.rememberSession()
    val bright = remember { litScheme() }
    val lit by remember(control, session) {
        derivedStateOf {
            val gesture = control.steady
            session.torch == true && gesture.camera == ClipCamera.FRONT && (gesture.stage == ClipStage.LOCKED || gesture.stage == ClipStage.HOLDING)
        }
    }
    ScreenBrightness(lit)
    val litAmount by animateFloatAsState(if (lit) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val base = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = if (litAmount == 0f) base else lerpScheme(base, bright, litAmount)) {
        ClipOverlayLayer(session, control, post, litAmount)
    }
}

internal fun litScheme(): ColorScheme = fallbackColorScheme(dark = false).copy(surface = Color.White)

private fun lerpScheme(from: ColorScheme, to: ColorScheme, fraction: Float): ColorScheme = from.copy(
    primary = lerp(from.primary, to.primary, fraction),
    onPrimary = lerp(from.onPrimary, to.onPrimary, fraction),
    primaryContainer = lerp(from.primaryContainer, to.primaryContainer, fraction),
    onPrimaryContainer = lerp(from.onPrimaryContainer, to.onPrimaryContainer, fraction),
    inversePrimary = lerp(from.inversePrimary, to.inversePrimary, fraction),
    secondary = lerp(from.secondary, to.secondary, fraction),
    onSecondary = lerp(from.onSecondary, to.onSecondary, fraction),
    secondaryContainer = lerp(from.secondaryContainer, to.secondaryContainer, fraction),
    onSecondaryContainer = lerp(from.onSecondaryContainer, to.onSecondaryContainer, fraction),
    tertiary = lerp(from.tertiary, to.tertiary, fraction),
    onTertiary = lerp(from.onTertiary, to.onTertiary, fraction),
    tertiaryContainer = lerp(from.tertiaryContainer, to.tertiaryContainer, fraction),
    onTertiaryContainer = lerp(from.onTertiaryContainer, to.onTertiaryContainer, fraction),
    background = lerp(from.background, to.background, fraction),
    onBackground = lerp(from.onBackground, to.onBackground, fraction),
    surface = lerp(from.surface, to.surface, fraction),
    onSurface = lerp(from.onSurface, to.onSurface, fraction),
    surfaceVariant = lerp(from.surfaceVariant, to.surfaceVariant, fraction),
    onSurfaceVariant = lerp(from.onSurfaceVariant, to.onSurfaceVariant, fraction),
    surfaceTint = lerp(from.surfaceTint, to.surfaceTint, fraction),
    inverseSurface = lerp(from.inverseSurface, to.inverseSurface, fraction),
    inverseOnSurface = lerp(from.inverseOnSurface, to.inverseOnSurface, fraction),
    error = lerp(from.error, to.error, fraction),
    onError = lerp(from.onError, to.onError, fraction),
    errorContainer = lerp(from.errorContainer, to.errorContainer, fraction),
    onErrorContainer = lerp(from.onErrorContainer, to.onErrorContainer, fraction),
    outline = lerp(from.outline, to.outline, fraction),
    outlineVariant = lerp(from.outlineVariant, to.outlineVariant, fraction),
    scrim = lerp(from.scrim, to.scrim, fraction),
    surfaceBright = lerp(from.surfaceBright, to.surfaceBright, fraction),
    surfaceDim = lerp(from.surfaceDim, to.surfaceDim, fraction),
    surfaceContainer = lerp(from.surfaceContainer, to.surfaceContainer, fraction),
    surfaceContainerHigh = lerp(from.surfaceContainerHigh, to.surfaceContainerHigh, fraction),
    surfaceContainerHighest = lerp(from.surfaceContainerHighest, to.surfaceContainerHighest, fraction),
    surfaceContainerLow = lerp(from.surfaceContainerLow, to.surfaceContainerLow, fraction),
    surfaceContainerLowest = lerp(from.surfaceContainerLowest, to.surfaceContainerLowest, fraction),
)

@Composable
private fun ClipOverlayLayer(session: ClipSession, control: ClipControl, post: ClipSender, lit: Float) {
    val gesture = control.steady
    val haptics = rememberHaptics()
    val flow = control.takeFlow
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { control.background() }
    val scope = rememberCoroutineScope()
    val zoom = remember { ClipZoomState(scope) }
    val view = remember { ClipPreviewState() }
    ClipCameraEffects(session, control, zoom, haptics, gesture.wantsCamera, gesture.capturing)
    ClipHapticEffects(control, haptics)
    val screen = rememberClipOverlayScreen(scope, control, haptics)
    val shown = remember { ShownStage() }.of(gesture.stage)
    LaunchedEffect(post) { flow.enter(post) }
    LaunchedEffect(session, gesture.stage) { flow.follow(gesture.stage, session, post, screen) }
    if (shown == null) {
        SideEffect { control.grown = 0f }
        return
    }
    if (gesture.stage == ClipStage.TAPPED) return
    BackHandler(onBack = flow::back)
    ClipOverlayContent(session, control, post, screen, zoom, view, shown, lit)
}

@Composable
private fun ClipOverlayContent(
    session: ClipSession,
    control: ClipControl,
    post: ClipSender,
    screen: ClipOverlayScreen,
    zoom: ClipZoomState,
    view: ClipPreviewState,
    shown: ClipStage,
    lit: Float,
) {
    val gesture = control.steady
    val flow = control.takeFlow
    // The same instance comes back after a move, and the trim panel is placed from it.
    var edit by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    // The coordinates do not notify on moves: the preview width read beside them recomputes the anchor after a window resize.
    val previewWidth = view.width
    val anchor = anchorOf(control.fab, screen.overlay)
    val motion = remember { ClipOverlayMotion(shown) }
    LaunchedEffect(shown) { flow.shown(shown) }
    val levels = rememberClipLevels(control, session)
    ClipMotionEffects(control, screen, motion, shown)
    val zoomDoubling = zoomDoublingPx()
    val overlayFill = MaterialTheme.colorScheme.surface.copy(alpha = OVERLAY_ALPHA + (1f - OVERLAY_ALPHA) * lit)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = motion.pressFade.value }
            .then(if (gesture.live) Modifier.blockTouches() else Modifier)
            .pointerInput(session, control) {
                detectTransformGestures { _, pan, factor, _ ->
                    if (control.gesture.stage == ClipStage.LOCKED) session.dragZoom(factor, pan.y, zoomDoubling)
                }
            }
            .onGloballyPositioned { screen.overlay = it },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 1f - screen.leaving.value }
                .background(overlayFill),
        ) {
            if (anchor != null) {
                ClipGestureControls(control, motion, levels, anchor, shown) { offered, placed ->
                    QuickSendButton(screen, offered, { flow.phase.send.flying }, { flow.sendNow(session, post, screen) }, placed)
                }
                ClipReviewControls(session, control, post, screen, motion, anchor, shown)
                ClipTrimSlot(session, control, screen, anchor) { edit }
            }
        }
        if (motion.morphing(shown) || gesture.stage == ClipStage.SENT) {
            val flying = flow.phase.send.flying
            SendLanding({ screen.leaving.value }, { rectIn(screen.overlay, screen.send) }, { rectIn(screen.overlay, control.fab) }, shown = { flying })
        }
        ClipPreviewColumn(session, control, screen, zoom, view, motion, levels, anchor, shown, previewWidth) { edit = it }
    }
}

@Composable
private fun rememberClipLevels(control: ClipControl, session: ClipSession): ClipLevels {
    val levels = remember { ClipLevels() }
    LaunchedEffect(control, session, levels) {
        snapshotFlow {
            Triple(control.elapsed, session.level, session.micBlocked)
        }.collect { (elapsed, level, blocked) -> levels.sample(elapsed, level, blocked) }
    }
    return levels
}

// The stage the overlay draws: a send leaves with the picture of the stage it was tapped on.
internal class ShownStage {
    private var live: ClipStage? = null

    // Null: the take finished before this overlay composed, so it has already left the screen.
    fun of(stage: ClipStage): ClipStage? {
        if (!stage.finished) live = stage
        return live?.let { if (stage == ClipStage.SENT) it else stage }
    }
}
