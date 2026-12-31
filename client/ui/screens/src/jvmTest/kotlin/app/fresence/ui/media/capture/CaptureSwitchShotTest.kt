package app.fresence.ui.media.capture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.Haptics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals

private object SilentHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

class CaptureSwitchShotTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val session = FakeClipSession()
    private val back = ImageBitmap(1, 1)
    private val front = ImageBitmap(1, 1)
    private val firstFrame = CompletableDeferred<Unit>()
    private lateinit var shots: CaptureShots

    private fun TestScope.camera(): CaptureControl {
        shots = closing(CaptureShots(agent, clock))
        return CaptureControl(CaptureState(Sample.friends, CaptureStage.Rest), shots, Haptics(null, SilentHaptics), backgroundScope) {}.also {
            it.attach(session, 64.dp)
            runCurrent()
        }
    }

    private fun CaptureControl.tap() {
        press()
        release()
    }

    private fun flipUnderWay(): CompletableDeferred<Unit> {
        val bound = CompletableDeferred<Unit>()
        session.shown = back
        session.onUse = { bound.await() }
        session.onFirstFrame = {
            firstFrame.await()
            session.shown = front
        }
        session.onShoot = { awaitCancellation() }
        return bound
    }

    @Test
    fun aShotTappedDuringAFlipDoesNotShowTheCameraBefore() = runTestOnMain {
        val control = camera()
        val bound = flipUnderWay()
        control.actions(CaptureActions()).flip()

        control.tap()
        control.tap()
        runCurrent()
        assertEquals(listOf(null, null), shots.ui.shots.map { it.cover })

        session.shown = null
        bound.complete(Unit)
        firstFrame.complete(Unit)
        runCurrent()
        assertEquals(listOf(front, front), shots.ui.shots.map { it.cover })
        assertEquals(2, session.photographed)
    }

    @Test
    fun aShotTappedBeforeTheFirstFrameGetsItsPictureWhileTheFileIsStillWritten() = runTestOnMain {
        val control = camera()
        flipUnderWay().complete(Unit)
        control.actions(CaptureActions()).flip()
        session.shown = null

        control.tap()
        runCurrent()
        assertEquals(0, session.photographed)

        firstFrame.complete(Unit)
        runCurrent()
        val shot = shots.ui.shots.single()
        assertEquals(front, shot.cover)
        assertEquals(ShotPhase.Finishing, shot.phase)
    }
}
