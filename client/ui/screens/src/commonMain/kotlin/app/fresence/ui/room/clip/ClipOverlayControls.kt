package app.fresence.ui.room.clip

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.photo_send
import app.fresence.ui.room.ClipSender
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import org.jetbrains.compose.resources.stringResource

private val ClipPauseGap = 16.dp
private const val SEND_ARMED_AT = 0.75f

@Composable
internal fun BoxScope.ClipGestureControls(
    control: ClipControl,
    motion: ClipOverlayMotion,
    levels: ClipLevels,
    anchor: Offset,
    shown: ClipStage,
    quickSend: @Composable (offered: Boolean, Modifier) -> Unit,
) {
    val gesture = control.steady
    val morphing = motion.morphing(shown)
    val rowDocked = control.takeFlow.phase.overlay.docked
    val rowShown = shown == ClipStage.LOCKED || motion.handsFreeSeen || morphing || gesture.stage == ClipStage.HOLDING && gesture.recording
    val haloMagnet = rememberSideMagnet(with(LocalDensity.current) { ClipThumbStep.toPx() }, control)
    Box(Modifier.centeredAt { anchor + haloMagnet.shown() }) { ClipHalo(levels, gesture.recording) }
    if (shown == ClipStage.HOLDING || motion.swipeSeen) {
        SwipeControls(
            control,
            anchor,
            hints = { motion.swipeFade.value },
            disc = { if (motion.handsFreeGrowth.value > 0f) 1f else motion.swipeFade.value },
            sides = !(rowDocked && rowShown),
        )
    }
    if (rowShown) {
        Box(Modifier.centeredAt { anchor }) {
            HandsFreeControls(
                control,
                { motion.handsFreeGrowth.value },
                Modifier,
                disc = !morphing,
                docked = rowDocked,
                quickSend = quickSend,
                quickSendOffered = shown == ClipStage.LOCKED && !morphing,
            )
        }
    }
}

// The quick send button is where the send flies from, as the Send pill is on the send step.
@Composable
internal fun QuickSendButton(screen: ClipOverlayScreen, offered: Boolean, flying: () -> Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(Res.string.photo_send)
    Tooltip(label, modifier) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier
                .size(ClipControlHeight)
                .onGloballyPositioned { if (offered) screen.send = it }
                .graphicsLayer { alpha = if (flying()) 0f else 1f }
                .testTag(CLIP_QUICK_SEND_TAG),
            shapes = IconButtonDefaults.shapes(),
        ) {
            Symbol("send", contentDescription = label)
        }
    }
}

@Composable
internal fun BoxScope.ClipReviewControls(
    session: ClipSession,
    control: ClipControl,
    post: ClipSender,
    screen: ClipOverlayScreen,
    motion: ClipOverlayMotion,
    anchor: Offset,
    shown: ClipStage,
) {
    val gesture = control.steady
    val flow = control.takeFlow
    val phase = flow.phase
    val flying = phase.send.flying
    if (motion.morphing(shown)) {
        if (motion.morphRunning) StopMorph({ motion.reviewGrowth.value }, { anchor }, { rectIn(screen.overlay, screen.send) })
        ClipSendControls(
            post,
            sending = gesture.stage == ClipStage.SENT,
            live = gesture.stage == ClipStage.REVIEWING,
            growth = { motion.reviewGrowth.value },
            center = { Offset(screen.overlay?.size?.width?.div(2f) ?: anchor.x, anchor.y) },
            onSend = { if (motion.reviewGrowth.value >= SEND_ARMED_AT) flow.send(session, post, screen) },
            editing = phase.overlay.trimming,
            sendModifier = Modifier.onGloballyPositioned { screen.send = it }.graphicsLayer { alpha = if (flying) 0f else 1f }.testTag(CLIP_SEND_TAG),
            roomsModifier = Modifier.onSizeChanged { screen.roomsHeight = it.height },
        )
    }
    if (gesture.recording) Box(Modifier.centeredAt { anchor }) { StopDiscTouch(control) }
}

@Composable
internal fun ClipTrimSlot(session: ClipSession, control: ClipControl, screen: ClipOverlayScreen, anchor: Offset, editNode: () -> LayoutCoordinates?) {
    val phase = control.takeFlow.phase
    val panelGap = with(LocalDensity.current) { ClipPauseGap.toPx() }
    val panelTop = {
        inOverlay(screen.overlay, editNode()) {
            Offset(0f, it.size.height.toFloat())
        }?.let { Offset(screen.overlay?.size?.width?.div(2f) ?: anchor.x, it.y + panelGap) }
    }
    val pauseFade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    Crossfade(phase.editor.takeIf { phase.overlay.trimming }, Modifier.pinnedAt(panelTop, pivotY = 0f), pauseFade) { reviewed ->
        if (reviewed != null) ClipTrimPanel(reviewed, session)
    }
}
