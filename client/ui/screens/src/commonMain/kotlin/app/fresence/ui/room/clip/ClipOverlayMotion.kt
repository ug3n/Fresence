package app.fresence.ui.room.clip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val PREVIEW_DELAY_MS = 350
private const val GROWTH_REST = 0.001f
private const val DISC_GROW_DAMPING = 0.5f
private val DiscGrow = Motion.pendulum(DISC_GROW_DAMPING, GROWTH_REST)

@Stable
internal class ClipOverlayMotion(shown: ClipStage) {
    val pressFade = Animatable(0f)
    var growing by mutableStateOf(false)
    val swipeFade = Animatable(if (shown == ClipStage.HOLDING) 1f else 0f)
    val swipeSeen by derivedStateOf { swipeFade.value > 0f }
    val handsFreeGrowth = Animatable(if (shown == ClipStage.LOCKED) 1f else 0f)
    val handsFreeSeen by derivedStateOf { handsFreeGrowth.value > 0f }
    val reviewGrowth = Animatable(if (shown == ClipStage.REVIEWING) 1f else 0f)
    private val reviewSeen by derivedStateOf { reviewGrowth.value > 0f }
    val morphRunning by derivedStateOf { reviewGrowth.value < 1f }

    fun morphing(shown: ClipStage): Boolean = shown == ClipStage.REVIEWING || reviewSeen

    fun running(screen: ClipOverlayScreen): Boolean =
        pressFade.isRunning || screen.leaving.isRunning || screen.landing.lift.isRunning || screen.landing.coverShown.isRunning ||
            swipeFade.isRunning || handsFreeGrowth.isRunning || reviewGrowth.isRunning || growing
}

@Composable
internal fun ClipMotionEffects(control: ClipControl, screen: ClipOverlayScreen, motion: ClipOverlayMotion, shown: ClipStage) {
    MarkFrames(FrameAction.CLIP_OVERLAY) { motion.running(screen) }
    ClipRevealEffects(motion, shown)
    ClipDiscEffects(control, motion)
}

@Composable
private fun ClipRevealEffects(motion: ClipOverlayMotion, shown: ClipStage) {
    val swiping = shown == ClipStage.HOLDING
    val handsFree = shown == ClipStage.LOCKED
    val reviewing = shown == ClipStage.REVIEWING
    val revealSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val pauseFade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(swiping) {
        if (!swiping) {
            motion.swipeFade.animateTo(0f, pauseFade)
        } else if (motion.handsFreeGrowth.value > 0f) {
            motion.swipeFade.animateTo(1f, revealSpec)
        } else {
            motion.swipeFade.snapTo(1f)
        }
    }
    LaunchedEffect(handsFree) { motion.handsFreeGrowth.animateTo(if (handsFree) 1f else 0f, Motion.page(GROWTH_REST)) }
    LaunchedEffect(reviewing) { motion.reviewGrowth.animateTo(if (reviewing) 1f else 0f, Motion.page(GROWTH_REST)) }
}

@Composable
private fun ClipDiscEffects(control: ClipControl, motion: ClipOverlayMotion) {
    val gesture = control.steady
    val holding = gesture.stage == ClipStage.HOLDING
    val sending = gesture.stage == ClipStage.SENT
    val pressSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    val revealSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(holding, gesture.revealed, sending) {
        if (gesture.revealed || sending) {
            motion.pressFade.animateTo(1f, revealSpec)
            return@LaunchedEffect
        }
        delay(PREVIEW_DELAY_MS.milliseconds)
        motion.pressFade.animateTo(if (holding) 1f else 0f, pressSpec)
    }
    val grown = (holding || gesture.revealed) && !sending && gesture.stage != ClipStage.CANCELLED
    LaunchedEffect(grown) {
        if (grown && !gesture.revealed) delay(PREVIEW_DELAY_MS.milliseconds)
        motion.growing = true
        try {
            animate(control.grown, if (grown) 1f else 0f, animationSpec = if (grown) DiscGrow else Motion.page(GROWTH_REST)) { now, _ -> control.grown = now }
        } finally {
            motion.growing = false
        }
    }
}
