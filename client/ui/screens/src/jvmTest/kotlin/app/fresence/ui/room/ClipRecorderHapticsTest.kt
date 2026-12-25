package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStartDelay
import app.fresence.ui.room.clip.flipped
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import kotlin.test.Test
import kotlin.test.assertEquals

private const val FRAME_MS = 16L
private const val THRESHOLD = 100f
private const val ARMED_PULL = 1f
private const val SHORT_OF_ARMING = 0.9f
private const val FAR_PAST = 2f
private const val STILL_ARMED = 0.85f
private const val RELEASED_PULL = 0.7f
private const val FLIP_PULL = 0.5f
private const val SHORT_OF_FLIP = 0.3f
private const val REARM_PULL = 0.1f

@OptIn(ExperimentalTestApi::class)
class ClipRecorderHapticsTest : MainClockTest() {
    private val control = ClipControl()
    private val post by lazy { testPost() }
    private val felt = mutableListOf<HapticFeedbackType?>()

    private fun ComposeUiTest.overlay() {
        mainClock.autoAdvance = false
        setContent {
            val haptics = Haptics(
                null,
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        felt += hapticFeedbackType
                    }
                },
            )
            MaterialTheme {
                CompositionLocalProvider(LocalHaptics provides haptics) {
                    WithRunner {
                        Box(Modifier.size(360.dp, 760.dp)) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp).size(ClipFabSize).onGloballyPositioned { control.fab = it })
                            ClipOverlay(IdleClipRecorder, control, post)
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.holding() {
        overlay()
        control.press()
        frames(ClipStartDelay.inWholeMilliseconds + 400)
        felt.clear()
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt() + 1) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.pull(x: Float, y: Float = 0f) {
        control.drag(x * THRESHOLD, y * THRESHOLD, THRESHOLD)
        frames(FRAME_MS * 2)
    }

    private val armed = Haptic.SWIPE_ARMED.token.compose
    private val disarmed = Haptic.SWIPE_DISARMED.token.compose
    private val flipped = Haptic.CAMERA_FLIPPED.token.compose

    @Test
    fun theTrashTicksOnceWhenTheSwipeArmsAndOnceWhenItLeavesTheDisc() = runOnMainClock {
        holding()
        pull(-SHORT_OF_ARMING)
        assertEquals(emptyList(), felt, "a swipe short of the trash is silent")
        pull(-ARMED_PULL)
        assertEquals(listOf(armed), felt)
        pull(-FAR_PAST)
        pull(-ARMED_PULL)
        pull(-STILL_ARMED)
        assertEquals(listOf(armed), felt, "staying on the trash adds no tick")
        pull(-RELEASED_PULL)
        assertEquals(listOf(armed, disarmed), felt)
        pull(-RELEASED_PULL / 2)
        assertEquals(listOf(armed, disarmed), felt, "staying off the trash adds no tick")
        pull(-ARMED_PULL)
        assertEquals(listOf(armed, disarmed, armed), felt)
    }

    @Test
    fun aFlickOntoTheTrashWithinOneFrameTicksTheCancelNotTheArming() = runOnMainClock {
        overlay()
        control.press()
        control.drag(-ARMED_PULL * THRESHOLD, 0f, THRESHOLD)
        control.release()
        frames(FRAME_MS * 4)
        assertEquals(listOf(Haptic.CLIP_CANCELLED.token.compose), felt)
    }

    @Test
    fun slidingRightFlipsTheCameraWithOneTickAndNoArmedTick() = runOnMainClock {
        holding()
        pull(SHORT_OF_FLIP)
        assertEquals(emptyList(), felt, "a slide short of the flip is silent")
        pull(FLIP_PULL)
        assertEquals(listOf(flipped), felt)
        pull(FAR_PAST)
        pull(ARMED_PULL)
        assertEquals(listOf(flipped), felt, "staying past the flip adds no tick and the right side never arms")
    }

    @Test
    fun slidingBackAndRightAgainFlipsOnceMore() = runOnMainClock {
        holding()
        pull(FLIP_PULL)
        pull(REARM_PULL)
        pull(FLIP_PULL)
        assertEquals(listOf(flipped, flipped), felt)
    }

    @Test
    fun slidingDownIsSilent() = runOnMainClock {
        holding()
        pull(0f, FAR_PAST)
        pull(0f, ARMED_PULL)
        assertEquals(emptyList(), felt)
    }

    @Test
    fun slidingFromTheFlipStraightToTheTrashArmsIt() = runOnMainClock {
        holding()
        pull(FLIP_PULL)
        pull(-ARMED_PULL)
        assertEquals(listOf(flipped, armed), felt)
    }

    @Test
    fun aTrashArmedBeforeTheOverlayHasItsFirstFrameStillTicksAndLeavingItTicksOut() = runOnMainClock {
        overlay()
        control.press()
        control.drag(-ARMED_PULL * THRESHOLD, 0f, THRESHOLD)
        frames(FRAME_MS * 3)
        assertEquals(listOf(armed), felt)
        pull(-RELEASED_PULL)
        assertEquals(listOf(armed, disarmed), felt)
    }

    @Test
    fun releasingARecordingTicksOnceAndPressingAgainIsSilent() = runOnMainClock {
        holding()
        control.release()
        frames(FRAME_MS * 2)
        assertEquals(listOf(Haptic.CLIP_RELEASED.token.compose), felt)
        felt.clear()
        control.press()
        frames(FRAME_MS * 2)
        assertEquals(emptyList(), felt)
    }

    @Test
    fun releasingOnTheTrashMakesTheCancelledTickAndNoSwipeTick() = runOnMainClock {
        holding()
        pull(-ARMED_PULL)
        felt.clear()
        control.release()
        frames(FRAME_MS * 2)
        assertEquals(listOf(Haptic.CLIP_CANCELLED.token.compose), felt)
    }
}
