package app.fresence.ui.room.clip

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val ClipTickGap = 30.milliseconds
private const val CLIP_COUNTDOWN_SECONDS = 5

@Composable
internal fun ClipHapticEffects(control: ClipControl, haptics: Haptics) {
    LaunchedEffect(control, haptics) {
        var last = control.gesture.let { if (it.stage.finished) it.copy(stage = ClipStage.HOLDING) else it.copy(trashArmed = false) }
        snapshotFlow { control.gesture }.collect { next ->
            hapticsBetween(last, next).forEachIndexed { index, haptic ->
                if (index > 0) delay(ClipTickGap)
                haptics.play(haptic)
            }
            last = next
        }
    }
    LaunchedEffect(control, haptics) {
        snapshotFlow { control.secondsLeft() }
            .distinctUntilChanged()
            .collect { left -> if (left != null && left in 1..CLIP_COUNTDOWN_SECONDS) haptics.play(Haptic.CLIP_ENDING) }
    }
}

private fun hapticsBetween(before: ClipGesture, after: ClipGesture): List<Haptic> =
    if (after.stage != before.stage) listOfNotNull(stageHaptic(before, after)) else hapticsWithinStage(before, after)

private fun stageHaptic(before: ClipGesture, after: ClipGesture): Haptic? = when (after.stage) {
    ClipStage.SENT -> Haptic.CLIP_RELEASED
    ClipStage.CANCELLED -> Haptic.CLIP_CANCELLED
    ClipStage.LOCKED -> when (before.stage) {
        ClipStage.HOLDING -> Haptic.CLIP_RELEASED
        ClipStage.REVIEWING -> Haptic.CLIP_RESUMED
        else -> null
    }
    ClipStage.REVIEWING -> when {
        before.stage == ClipStage.SENT -> null
        after.recorded >= ClipMaxLength -> Haptic.CLIP_FULL
        else -> Haptic.CLIP_PAUSED
    }
    ClipStage.IDLE, ClipStage.HOLDING, ClipStage.TAPPED -> null
}

private fun hapticsWithinStage(before: ClipGesture, after: ClipGesture): List<Haptic> = listOfNotNull(
    when {
        after.recording && !before.recording -> Haptic.CLIP_STARTED
        after.camera != before.camera -> Haptic.CAMERA_FLIPPED
        else -> null
    },
    Haptic.SWIPE_DISARMED.takeIf { before.trashArmed && !after.trashArmed },
    Haptic.SWIPE_ARMED.takeIf { after.trashArmed && !before.trashArmed },
)

private fun ClipControl.secondsLeft(): Int? = if (gesture.capturing && gesture.recording) ceil((ClipMaxLength - elapsed) / 1.seconds).toInt() else null
